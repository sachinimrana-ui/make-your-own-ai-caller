package dev.aicaller.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Reads WhatsApp message notifications, asks our service for a reply, and sends it. */
public class ReplyService extends NotificationListenerService {
    static final String URL_REPLY = Config.SERVICE + "/api/reply";
    static final String URL_MISSED = Config.SERVICE + "/api/missed";
    private static final String FALLBACK = "Thank you for your message. Our team will get back to you shortly."
            + (Config.OFFICE_PHONE.isEmpty() ? "" : " For anything urgent, please call " + Config.OFFICE_PHONE + ".");
    /** Wait this long after a message, so several quick messages get one reply. */
    private static final long GATHER_MS = 5000;
    /** Older messages are skipped, so turning the bot on never answers old chats. */
    private static final long MAX_AGE_MS = 10 * 60 * 1000;

    // One worker thread: chats are answered in order and no state needs locking.
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final Map<String, StatusBarNotification> waiting = new HashMap<>();

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("bot", MODE_PRIVATE);
    }

    static void log(Context c, String line) {
        SharedPreferences p = prefs(c);
        String now = new SimpleDateFormat("d MMM HH:mm:ss", Locale.UK).format(new Date());
        String all = now + "  " + line + "\n" + p.getString("log", "");
        p.edit().putString("log", all.substring(0, Math.min(all.length(), 6000))).apply();
    }

    @Override
    public void onListenerConnected() {
        log(this, "Connected to notifications");
        // Some phones close background apps every few minutes; a foreground service is closed last.
        try {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("bot", "Bot is running", NotificationManager.IMPORTANCE_LOW));
            startForegroundService(new Intent(this, ReplyService.class));
            startForeground(1, new Notification.Builder(this, "bot").setSmallIcon(android.R.drawable.sym_action_chat)
                    .setContentTitle("AI Caller is running").setOngoing(true).build(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } catch (RuntimeException e) {
            log(this, "Could not run in the foreground: " + e);
        }
        MissedCalls.sync(this);
        // Answer what arrived while the app was closed (answer() skips old and already answered messages).
        for (StatusBarNotification sbn : getActiveNotifications()) onNotificationPosted(sbn);
    }

    @Override
    public void onListenerDisconnected() {
        log(this, "Disconnected from notifications");
        requestRebind(new ComponentName(this, ReplyService.class));
    }

    @Override
    public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        String pkg = sbn.getPackageName();
        if (!pkg.equals("com.whatsapp") && !pkg.equals("com.whatsapp.w4b")) return;
        Notification n = sbn.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || replyAction(n) == null) return;
        if (n.extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) return;
        worker.execute(() -> {
            if (waiting.put(sbn.getKey(), sbn) == null)
                worker.schedule(() -> answer(sbn.getKey()), GATHER_MS, TimeUnit.MILLISECONDS);
        });
    }

    private static Notification.Action replyAction(Notification n) {
        if (n.actions == null) return null;
        for (Notification.Action a : n.actions)
            if (a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) return a;
        return null;
    }

    private void answer(String key) {
        StatusBarNotification sbn = waiting.remove(key);
        SharedPreferences p = prefs(this);
        if (sbn == null || !p.getBoolean("on", false)) return;
        String title = "?";
        try {
            Notification n = sbn.getNotification();
            Parcelable[] raw = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (raw == null) return;
            List<Notification.MessagingStyle.Message> all = Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw);
            Person me = n.extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON, Person.class);
            String self = me == null || me.getName() == null ? null : me.getName().toString();

            String chat = sbn.getPackageName() + ":" + (sbn.getTag() != null ? sbn.getTag() : sbn.getKey());
            JSONArray past = new JSONArray(p.getString("sent:" + chat, "[]")); // [[time, text], ...] newest last
            List<String> sent = new ArrayList<>();
            int recent = 0;
            for (int i = 0; i < past.length(); i++) {
                sent.add(past.getJSONArray(i).getString(1).trim());
                if (past.getJSONArray(i).getLong(0) > System.currentTimeMillis() - Guard.WINDOW_MS) recent++;
            }
            long done = Math.max(p.getLong("done:" + chat, 0), System.currentTimeMillis() - MAX_AGE_MS);
            long newest = done;
            StringBuilder text = new StringBuilder();
            for (Notification.MessagingStyle.Message m : all) {
                if (m.getText() == null || m.getTimestamp() <= done) continue;
                Person who = m.getSenderPerson();
                String name = who == null || who.getName() == null ? null : who.getName().toString();
                if (Guard.isOwn(name, self, m.getText().toString(), sent)) continue;
                title = name;
                if (text.length() > 0) text.append('\n');
                text.append(m.getText());
                newest = Math.max(newest, m.getTimestamp());
            }
            if (text.length() == 0) return;
            String only = p.getString("only", "");
            if (Guard.listed(p.getString("ignore", ""), title) || (!only.isBlank() && !Guard.listed(only, title))) return;
            if (System.currentTimeMillis() < p.getLong("paused:" + chat, 0)) return;
            if (recent >= Guard.MAX_REPLIES) {
                p.edit().putLong("paused:" + chat, System.currentTimeMillis() + Guard.PAUSE_MS).commit();
                log(this, "PAUSED " + title + " for 12 hours: too many replies in 10 minutes");
                return;
            }
            // Marked before sending: one missed reply is better than answering the same message twice.
            p.edit().putLong("done:" + chat, newest).commit();

            JSONObject query = new JSONObject().put("sender", title).put("message", text.toString())
                    .put("isGroup", false).put("chatId", chat).put("isTestMessage", false);
            JSONArray replies = ask(p.getString("secret", ""), new JSONObject().put("query", query));
            for (int i = 0; i < replies.length(); i++) {
                JSONObject r = replies.getJSONObject(i);
                int min = r.optInt("delay", 0), max = Math.max(min, r.optInt("delayMax", min));
                Thread.sleep(1000L * (min + (int) (Math.random() * (max - min + 1))));
                if (!p.getBoolean("on", false)) { log(this, "Switched off, reply to " + title + " not sent"); return; }
                // Remembered before sending, because WhatsApp shows it back to us straight away.
                past.put(new JSONArray().put(System.currentTimeMillis()).put(r.getString("message")));
                while (past.length() > 2 * Guard.MAX_REPLIES) past.remove(0);
                p.edit().putString("sent:" + chat, past.toString()).commit();
                send(replyAction(n), r.getString("message"));
            }
            log(this, "Replied to " + title);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log(this, "NO REPLY to " + title + ": " + e);
        }
    }

    /** Three tries; if the service stays unreachable the client still gets a polite answer. */
    private JSONArray ask(String secret, JSONObject body) throws Exception {
        for (int i = 1; ; i++) {
            try {
                return post(URL_REPLY, secret, body).getJSONArray("replies");
            } catch (Exception e) {
                log(this, "Try " + i + " failed: " + e);
                if (i == 3) return new JSONArray().put(new JSONObject().put("message", FALLBACK));
                Thread.sleep(5000L * i);
            }
        }
    }

    static JSONObject post(String url, String secret, JSONObject body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(65000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("X-Api-Key", secret);
            try (OutputStream o = c.getOutputStream()) {
                o.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (c.getResponseCode() != 200) throw new Exception("service answered " + c.getResponseCode());
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                in.transferTo(b);
            }
            return new JSONObject(b.toString("UTF-8"));
        } finally {
            c.disconnect();
        }
    }

    private void send(Notification.Action a, String message) throws PendingIntent.CanceledException {
        Bundle results = new Bundle();
        for (RemoteInput r : a.getRemoteInputs()) results.putCharSequence(r.getResultKey(), message);
        Intent fill = new Intent();
        RemoteInput.addResultsToIntent(a.getRemoteInputs(), fill, results);
        a.actionIntent.send(this, 0, fill);
    }
}
