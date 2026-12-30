package dev.aicaller.app;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.provider.CallLog.Calls;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Missed calls of the last 2 days, read from the phone's own call list. */
final class MissedCalls {
    private static final long DAYS_MS = 48 * 60 * 60 * 1000L;

    private MissedCalls() {}

    static List<Guard.Call> load(Context c) {
        List<Guard.Call> all = new ArrayList<>();
        if (c.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return all;
        String[] cols = {Calls.NUMBER, Calls.CACHED_NAME, Calls.TYPE, Calls.DATE, Calls.DURATION};
        String[] since = {String.valueOf(System.currentTimeMillis() - DAYS_MS)};
        try (Cursor q = c.getContentResolver().query(Calls.CONTENT_URI, cols, Calls.DATE + " > ?", since, Calls.DATE + " DESC")) {
            while (q != null && q.moveToNext())
                all.add(new Guard.Call(q.getString(0), q.getString(1), q.getInt(2), q.getLong(3), q.getInt(4)));
        }
        return Guard.missed(all, ReplyService.prefs(c).getString("ignore", ""));
    }

    /** Sends the list to our service. A failure is retried at the next call or when the app is opened. */
    static void sync(Context context) {
        Context c = context.getApplicationContext();
        new Thread(() -> {
            try {
                Thread.sleep(3000); // Android writes the call list just after the call ends
                send(c);
            } catch (Exception e) {
                ReplyService.log(c, "Missed calls not sent, will try again: " + e);
            }
        }).start();
    }

    private static synchronized void send(Context c) throws Exception {
        SharedPreferences p = ReplyService.prefs(c);
        String secret = p.getString("secret", "");
        JSONArray calls = new JSONArray();
        for (Guard.Call m : load(c))
            calls.put(new JSONObject().put("number", m.number).put("name", m.name).put("at", m.at).put("returned", m.returned));
        if (secret.isEmpty() || calls.length() == 0 || calls.toString().equals(p.getString("callsSent", ""))) return;
        ReplyService.post(ReplyService.URL_MISSED, secret, new JSONObject().put("calls", calls));
        p.edit().putString("callsSent", calls.toString()).commit();
        ReplyService.log(c, "Missed-call list sent to the Excel: " + calls.length());
    }
}
