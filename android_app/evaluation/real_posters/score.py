"""Score a locally captured real-phone OCR record against frozen factual labels."""
import argparse
import importlib.util
import json
from pathlib import Path


def score(record_path, gold_path):
    spec = importlib.util.spec_from_file_location("event_evaluator", Path(__file__).resolve().parents[1] / "evaluate.py")
    evaluator = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(evaluator)
    records = json.loads(Path(record_path).read_text())
    gold = json.loads(Path(gold_path).read_text())
    result = []
    for sample in gold["samples"]:
        row = next(r for r in records if r["image"] == sample["id"] + ".png")
        result.append({"id": sample["id"], "split": sample["split"], "ms": row["ms"],
                       "score": evaluator.score_case(sample["events"], row["parsed"]["events"])})
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("record", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    result = score(args.record, Path(__file__).with_name("gold-frozen.json"))
    args.output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
    for row in result:
        s = row["score"]
        print(row["id"], row["ms"], "ms", s["fully_correct_events"], "/", s["gold_events"], "fully correct", len(s["extra_events"]), "extra")
