package se.hemmet.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONObject;

public class ReminderReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String kind = i.getStringExtra("kind");
        int index = i.getIntExtra("index", 0);
        JSONObject o = Reminders.load(c);
        if ("alarm".equals(kind)) {
            JSONArray alarms = o.optJSONArray("alarms");
            JSONObject a = alarms == null ? null : alarms.optJSONObject(index);
            if (a != null) Notify.show(c, 200 + index, a.optString("title", "Hemmet"), a.optString("text", ""));
        } else {
            String text = o.optString("text", "Dags att kolla dagens sysslor");
            int waiting = Store.count(c);
            if (waiting > 0) text += " Chefen har " + waiting + (waiting == 1 ? " ny sak" : " nya saker") + " att gå igenom.";
            Notify.show(c, 100, o.optString("title", "Hemmet"), text);
            Reminders.scheduleAll(c); // next day
        }
    }
}
