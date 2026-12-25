package com.group7.eventtodo;

import android.app.Activity;
import android.app.NotificationManager;
import android.os.Bundle;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/** Compiled only into the separate QA application. */
public class TimelineActivity extends Activity {
    private static final ExecutorService EXECUTOR=Executors.newSingleThreadExecutor();
    private static void write(File file,String text) throws Exception {
        try(FileOutputStream stream=new FileOutputStream(file)) { stream.write(text.getBytes(StandardCharsets.UTF_8)); }
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if(!getPackageName().equals("com.group7.eventtodo.qa"))throw new IllegalStateException("QA package required");
        TextView view=new TextView(this);view.setText("正在執行隔離驗收測試…");view.setTextSize(18);view.setPadding(24,64,24,24);setContentView(view);
        if(state!=null) { view.setText("此驗收已開始，避免重複建立測試提醒。");return; }
        String action=getIntent().getStringExtra("scenario");
        final String scenario=action==null?"matrix":action;
        EXECUTOR.execute(()-> {
            File directory=new File(getFilesDir(),"timeline-qa");directory.mkdirs();
            try {
                ReminderScheduler.INSTANCE.channel(this);
                if(scenario.equals("cleanup")) {
                    File[] files=directory.listFiles();
                    if(files!=null)for(File file:files)if(file.getName().endsWith(".json")) {
                        String text=new String(java.nio.file.Files.readAllBytes(file.toPath()),StandardCharsets.UTF_8);
                        JSONArray rows=new JSONArray(text);
                        for(int i=0;i<rows.length();i++) {
                            int id=rows.getJSONObject(i).getInt("task_id");
                            String raw=Core.INSTANCE.call(this,"get_task",id);
                            if(!raw.equals("null")&&new JSONObject(raw).getString("title").startsWith("__TIMELINE_QA__"))
                                ReminderScheduler.INSTANCE.cancel(this,Core.INSTANCE.objectCall(this,"delete_task",id));
                        }
                    }
                    getSystemService(NotificationManager.class).cancelAll();
                    runOnUiThread(()->view.setText("測試資料已清理"));return;
                }
                String[] names=scenario.equals("matrix")?new String[]{"normal","cancelled","completed","edited","restored"}:new String[]{scenario};
                long delay=Math.max(5000,Math.min(600000,getIntent().getLongExtra("delay_ms",20000)));
                JSONArray rows=new JSONArray();long now=System.currentTimeMillis();
                for(String name:names) {
                    if(!Arrays.asList("normal","cancelled","completed","edited","restored","doze","reboot").contains(name))throw new IllegalArgumentException("Unknown scenario");
                    JSONObject payload=new JSONObject().put("title","__TIMELINE_QA__ "+name+" "+now)
                        .put("date",LocalDate.now().plusDays(1).toString()).put("confirmed",true)
                        .put("start_time","14:00").put("end_time","16:00").put("location","QA test");
                    int id=Core.INSTANCE.objectCall(this,"save_task",payload.toString()).getJSONArray("task_ids").getInt(0);
                    long fire=now+delay;
                    int rid=Core.INSTANCE.objectCall(this,"schedule_reminder",id,fire,"test").getInt("reminder_id");
                    JSONObject row=new JSONObject().put("scenario",name).put("task_id",id).put("reminder_id",rid).put("fire_at",fire).put("scheduled_at",now);
                    rows.put(row);write(new File(directory,scenario+".json"),rows.toString(2));
                    if(!name.equals("restored"))row.put("exact",ReminderScheduler.INSTANCE.schedule(this,rid,fire));
                    if(name.equals("cancelled"))ReminderScheduler.INSTANCE.cancel(this,Core.INSTANCE.objectCall(this,"cancel_reminders",id));
                    if(name.equals("completed"))ReminderScheduler.INSTANCE.cancel(this,Core.INSTANCE.objectCall(this,"set_completed",id,true));
                    if(name.equals("edited")) {
                        payload.put("date",LocalDate.now().plusDays(2).toString());
                        ReminderScheduler.INSTANCE.cancel(this,Core.INSTANCE.objectCall(this,"update_task",id,payload.toString()));
                    }
                    write(new File(directory,scenario+".json"),rows.toString(2));
                }
                if(Arrays.asList(names).contains("restored"))ReminderScheduler.INSTANCE.restore(this);
                runOnUiThread(()-> { view.setText("已排程 "+scenario+"；只使用隔離的QA資料。");moveTaskToBack(true); });
            } catch(Exception error) {
                try { write(new File(directory,"error.txt"),error.toString()); }catch(Exception ignored) {}
                runOnUiThread(()->view.setText("測試失敗："+error.getMessage()));
            }
        });
    }
}
