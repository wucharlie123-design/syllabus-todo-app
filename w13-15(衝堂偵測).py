import hashlib
import json
import re
import sqlite3
from datetime import datetime
from typing import Any, Dict, List, Optional


class SnaPlanBackendEngine:
    """
    SnaPlan 端側後端與資料庫核心引擎 (執行於 Android Chaquopy 環境)
    包含：
    1. OCR 原始文字解析與日期時間正規化
    2. 草稿防呆驗證 (Validation Gate)
    3. W13: 時間區間重疊衝堂偵測 (Schedule Conflict Detection)
    4. W14: 系統行事曆 Event ID 雙向同步欄位支援
    5. W15: 雜湊去重驗證 (Duplicate Prevention) 與 ACID 交易容錯處理
    """

    def __init__(self, db_path: str = "snaplan.db"):
        self.db_path = db_path
        self._init_database()

    def _get_connection(self) -> sqlite3.Connection:
        conn = sqlite3.connect(self.db_path)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys = ON;")
        return conn

    def _init_database(self) -> None:
        """初始化 SQLite 資料表結構"""
        with self._get_connection() as conn:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS tasks (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    event_hash TEXT UNIQUE NOT NULL,
                    title TEXT NOT NULL,
                    start_date TEXT NOT NULL,
                    end_date TEXT NOT NULL,
                    start_time TEXT,
                    end_time TEXT,
                    location TEXT,
                    status TEXT DEFAULT 'PENDING',
                    calendar_event_id INTEGER,
                    created_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS reminders (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    task_id INTEGER NOT NULL,
                    trigger_timestamp INTEGER NOT NULL,
                    alarm_request_code INTEGER NOT NULL,
                    is_active INTEGER DEFAULT 1,
                    FOREIGN KEY (task_id) REFERENCES tasks(id) ON DELETE CASCADE
                );

                CREATE INDEX IF NOT EXISTS idx_tasks_date ON tasks(start_date, end_date);
                """
            )

    # =========================================================================
    # 1. OCR 文字解析與日期/時間正規化
    # =========================================================================
    def parse_ocr_text(self, raw_text: str) -> Dict[str, Any]:
        """
        將 ML Kit / Tesseract 辨識出的多行文字抽取為標準化草稿欄位。
        避免將時間區間 (如 17:00-21:00) 誤判為日期。
        """
        lines = [line.strip() for line in raw_text.splitlines() if line.strip()]
        title = lines[0] if lines else ""

        # 抽取日期 (支援 2026/12/4 或 2026-12-04)
        date_match = re.search(r"(20\d{2})[/\-年](\d{1,2})[/\-月](\d{1,2})", raw_text)
        start_date = ""
        if date_match:
            y, m, d = date_match.groups()
            start_date = f"{int(y):04d}-{int(m):02d}-{int(d):02d}"

        # 抽取時間或時間區間 (支援 17:00 或 14:00~16:00)
        time_range_match = re.search(
            r"(\d{1,2}:\d{2})\s*(?:[~～\-–至到]\s*(\d{1,2}:\d{2}))?", raw_text
        )
        start_time = ""
        end_time = ""
        if time_range_match:
            start_time = self._normalize_time(time_range_match.group(1))
            if time_range_match.group(2):
                end_time = self._normalize_time(time_range_match.group(2))

        # 抽取地點關鍵字
        location = ""
        for line in lines:
            loc_match = re.search(r"(?:地點|Location|教室|場地)[：:\s|｜]+(.+)", line, re.IGNORECASE)
            if loc_match:
                location = loc_match.group(1).strip()
                break

        draft = {
            "title": title,
            "start_date": start_date,
            "end_date": start_date,
            "start_time": start_time,
            "end_time": end_time,
            "location": location,
        }
        draft["validation"] = self.validate_draft(draft)
        return draft

    @staticmethod
    def _normalize_time(t_str: str) -> str:
        parts = t_str.split(":")
        return f"{int(parts[0]):02d}:{int(parts[1]):02d}"

    # =========================================================================
    # 2. 草稿安全閘門 (Validation Safety Gate)
    # =========================================================================
    def validate_draft(self, draft: Dict[str, Any]) -> Dict[str, Any]:
        """驗證日期、時間格式合法性，防止髒資料寫入 SQLite"""
        errors: List[str] = []

        if not draft.get("title", "").strip():
            errors.append("事件名稱不可為空")

        start_date = draft.get("start_date", "")
        end_date = draft.get("end_date") or start_date
        try:
            dt_start = datetime.strptime(start_date, "%Y-%m-%d")
            dt_end = datetime.strptime(end_date, "%Y-%m-%d")
            if dt_end < dt_start:
                errors.append("結束日期不可早於開始日期")
        except ValueError:
            errors.append("日期格式必須為 YYYY-MM-DD")

        start_time = draft.get("start_time", "")
        end_time = draft.get("end_time", "")
        for label, t_val in [("開始時間", start_time), ("結束時間", end_time)]:
            if t_val:
                try:
                    datetime.strptime(t_val, "%H:%M")
                except ValueError:
                    errors.append(f"{label}格式必須為 HH:MM")

        if start_time and end_time and not errors:
            if start_date == end_date and end_time <= start_time:
                errors.append("同日活動結束時間必須晚於開始時間")

        return {"is_valid": len(errors) == 0, "errors": errors}

    # =========================================================================
    # 3. W13: 行程衝堂偵測 (Schedule Conflict Detection)
    # =========================================================================
    def detect_conflicts(
        self,
        start_date: str,
        start_time: Optional[str],
        end_time: Optional[str],
        exclude_task_id: Optional[int] = None,
    ) -> List[Dict[str, Any]]:
        """
        檢查同一天內是否存在時間區間重疊的待辦活動：
        重疊條件：NewStart < ExistingEnd AND NewEnd > ExistingStart
        若未填結束時間，預設以開始時間 + 60 分鐘估算重疊區間。
        """
        if not start_date or not start_time:
            return []

        new_start_min = self._time_to_minutes(start_time)
        new_end_min = (
            self._time_to_minutes(end_time) if end_time else new_start_min + 60
        )

        query = """
            SELECT id, title, start_date, start_time, end_time, location
            FROM tasks
            WHERE start_date = ? AND status = 'PENDING' AND start_time IS NOT NULL AND start_time != ''
        """
        params: List[Any] = [start_date]
        if exclude_task_id is not None:
            query += " AND id != ?"
            params.append(exclude_task_id)

        conflicts: List[Dict[str, Any]] = []
        with self._get_connection() as conn:
            rows = conn.execute(query, params).fetchall()
            for row in rows:
                ex_start = self._time_to_minutes(row["start_time"])
                ex_end = (
                    self._time_to_minutes(row["end_time"])
                    if row["end_time"]
                    else ex_start + 60
                )
                if new_start_min < ex_end and new_end_min > ex_start:
                    conflicts.append(dict(row))

        return conflicts

    @staticmethod
    def _time_to_minutes(hhmm: str) -> int:
        h, m = map(int, hhmm.split(":"))
        return h * 60 + m

    # =========================================================================
    # 4. W14 & W15: 防重複寫入、ACID 交易儲存與系統行事曆 ID 綁定
    # =========================================================================
    @staticmethod
    def compute_event_hash(title: str, start_date: str, start_time: str = "") -> str:
        """產生事件唯一指紋，防止同一張海報重複匯入或連點儲存"""
        normalized = f"{title.strip().lower()}|{start_date.strip()}|{start_time.strip()}"
        return hashlib.sha256(normalized.encode("utf-8")).hexdigest()

    def save_task(
        self,
        draft: Dict[str, Any],
        calendar_event_id: Optional[int] = None,
        allow_conflict: bool = False,
    ) -> Dict[str, Any]:
        """
        寫入任務至本機 SQLite (含欄位驗證、去重檢查、衝堂檢查與 ACID 交易)。
        回傳 JSON 結構供 Kotlin 前端 UI 與 AlarmManager 使用。
        """
        validation = self.validate_draft(draft)
        if not validation["is_valid"]:
            return {
                "status": "VALIDATION_ERROR",
                "errors": validation["errors"],
            }

        title = draft["title"].strip()
        start_date = draft["start_date"].strip()
        end_date = (draft.get("end_date") or start_date).strip()
        start_time = (draft.get("start_time") or "").strip()
        end_time = (draft.get("end_time") or "").strip()
        location = (draft.get("location") or "").strip()

        # W13: 衝堂檢查
        if not allow_conflict:
            conflicts = self.detect_conflicts(start_date, start_time, end_time)
            if conflicts:
                return {
                    "status": "CONFLICT_DETECTED",
                    "conflicts": conflicts,
                }

        # W15: 雜湊去重檢查
        event_hash = self.compute_event_hash(title, start_date, start_time)
        now_iso = datetime.now().isoformat(timespec="seconds")

        try:
            with self._get_connection() as conn:
                cursor = conn.execute(
                    """
                    INSERT INTO tasks (
                        event_hash, title, start_date, end_date,
                        start_time, end_time, location, calendar_event_id, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    (
                        event_hash,
                        title,
                        start_date,
                        end_date,
                        start_time,
                        end_time,
                        location,
                        calendar_event_id,
                        now_iso,
                    ),
                )
                task_id = cursor.lastrowid
                return {
                    "status": "SUCCESS",
                    "task_id": task_id,
                    "calendar_event_id": calendar_event_id,
                }
        except sqlite3.IntegrityError:
            return {
                "status": "DUPLICATE_EVENT",
                "message": "此活動已存在於待辦清單中，已自動攔截重複寫入。",
            }
        except Exception as exc:
            return {
                "status": "DB_ERROR",
                "message": str(exc),
            }

    def update_calendar_event_id(self, task_id: int, calendar_event_id: int) -> bool:
        """W14: Kotlin 端寫入 CalendarContract 後，回存系統行事曆 event_id"""
        with self._get_connection() as conn:
            cur = conn.execute(
                "UPDATE tasks SET calendar_event_id = ? WHERE id = ?",
                (calendar_event_id, task_id),
            )
            return cur.rowcount > 0

    def delete_task(self, task_id: int) -> Dict[str, Any]:
        """刪除任務並回傳需取消的 alarm_request_code 與 calendar_event_id 供 Kotlin 同步清理"""
        with self._get_connection() as conn:
            task_row = conn.execute(
                "SELECT calendar_event_id FROM tasks WHERE id = ?", (task_id,)
            ).fetchone()
            if not task_row:
                return {"status": "NOT_FOUND"}

            alarm_rows = conn.execute(
                "SELECT alarm_request_code FROM reminders WHERE task_id = ? AND is_active = 1",
                (task_id,),
            ).fetchall()
            alarm_codes = [r["alarm_request_code"] for r in alarm_rows]

            conn.execute("DELETE FROM tasks WHERE id = ?", (task_id,))
            return {
                "status": "DELETED",
                "cancelled_alarm_codes": alarm_codes,
                "calendar_event_id": task_row["calendar_event_id"],
            }


# =============================================================================
# Chaquopy 橋接進入點 (供 Kotlin 直接呼叫並回傳 JSON 字串)
# =============================================================================
def chaquopy_process_and_save(raw_ocr_text: str, db_path: str) -> str:
    engine = SnaPlanBackendEngine(db_path=db_path)
    draft = engine.parse_ocr_text(raw_ocr_text)
    return json.dumps(draft, ensure_ascii=False)


# =============================================================================
# 本機單元測試 (執行 python schedule_engine.py 即可驗證)
# =============================================================================
if __name__ == "__main__":
    engine = SnaPlanBackendEngine(db_path=":memory:")

    sample_poster = """
    2026交清十六系聯合耶誕舞會
    日期｜2026/12/4 (五) 17:00-21:30開始進場
    地點｜芙洛麗大飯店
    """

    parsed = engine.parse_ocr_text(sample_poster)
    print("1. OCR 解析結果:", json.dumps(parsed, ensure_ascii=False))

    res1 = engine.save_task(parsed, calendar_event_id=9001)
    print("2. 首次儲存結果:", res1)

    res_dup = engine.save_task(parsed)
    print("3. 重複寫入攔截:", res_dup)

    overlap_event = {
        "title": "資工系專題口試",
        "start_date": "2026-12-04",
        "start_time": "18:00",
        "end_time": "19:30",
        "location": "工程三館",
    }
    res_conflict = engine.save_task(overlap_event)
    print("4. 衝堂偵測結果:", json.dumps(res_conflict, ensure_ascii=False))