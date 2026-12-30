package dev.aicaller.app;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private TextView status, log;
    private LinearLayout toReturn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences p = ReplyService.prefs(this);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        box.setFitsSystemWindows(true);

        Switch on = new Switch(this);
        on.setText("Answer WhatsApp messages");
        on.setTextSize(18);
        on.setMinHeight(pad * 3);
        on.setChecked(p.getBoolean("on", false));
        on.setOnCheckedChangeListener((v, c) -> {
            p.edit().putBoolean("on", c).apply();
            ReplyService.log(this, c ? "Switched ON" : "Switched OFF");
            refresh();
        });
        box.addView(on);

        Switch calls = new Switch(this);
        calls.setText("Text people whose phone call I miss (SMS)");
        calls.setTextSize(18);
        calls.setMinHeight(pad * 3);
        calls.setChecked(p.getBoolean("calls", false));
        calls.setOnCheckedChangeListener((v, c) -> {
            p.edit().putBoolean("calls", c).apply();
            ReplyService.log(this, c ? "Missed-call SMS ON" : "Missed-call SMS OFF");
            if (c) requestPermissions(MissedCallReceiver.NEEDS, 1);
            refresh();
        });
        box.addView(calls);

        Switch ai = new Switch(this);
        ai.setText("AI answers calls after 4 rings");
        ai.setTextSize(18);
        ai.setMinHeight(pad * 3);
        ai.setChecked(p.getBoolean("ai", false));
        ai.setOnCheckedChangeListener((v, c) -> {
            p.edit().putBoolean("ai", c).apply();
            ReplyService.log(this, c ? "AI calls ON" : "AI calls OFF");
            refresh();
        });
        box.addView(ai);

        toReturn = new LinearLayout(this);
        toReturn.setOrientation(LinearLayout.VERTICAL);
        box.addView(toReturn);

        status = new TextView(this);
        box.addView(status);

        Button access = new Button(this);
        access.setText("Notification access");
        access.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        box.addView(access);

        EditText ignore = new EditText(this);
        ignore.setHint("Never reply to: names as WhatsApp shows them, separated by commas");
        ignore.setText(p.getString("ignore", ""));
        box.addView(ignore);
        EditText only = new EditText(this);
        only.setHint("Test mode, reply ONLY to: names (empty = everyone)");
        only.setText(p.getString("only", ""));
        box.addView(only);
        EditText wa = new EditText(this);
        wa.setHint("This phone's WhatsApp number, without country code (link in the SMS)");
        wa.setInputType(InputType.TYPE_CLASS_PHONE);
        wa.setText(p.getString("wa", ""));
        box.addView(wa);
        Button saveIgnore = new Button(this);
        saveIgnore.setText("Save names and number");
        saveIgnore.setOnClickListener(v -> {
            p.edit().putString("ignore", ignore.getText().toString().trim())
                    .putString("only", only.getText().toString().trim())
                    .putString("wa", wa.getText().toString().replaceAll("[^0-9]", "").replaceFirst("^(" + Config.COUNTRY_CODE + "|0)(?=" + Config.LOCAL_MOBILE + "$)", "")).apply();
            ReplyService.log(this, "Names and number saved");
            refresh();
        });
        box.addView(saveIgnore);

        EditText secret = new EditText(this);
        secret.setHint("Service password");
        secret.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(secret);
        Button save = new Button(this);
        save.setText("Save password");
        save.setOnClickListener(v -> {
            String s = secret.getText().toString().trim();
            if (s.isEmpty()) return;
            p.edit().putString("secret", s).apply();
            secret.setText("");
            refresh();
        });
        box.addView(save);

        log = new TextView(this);
        log.setTextIsSelectable(true);
        box.addView(log);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        MissedCalls.sync(this);
        refresh();
    }

    private void refresh() {
        SharedPreferences p = ReplyService.prefs(this);
        boolean access = getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(new ComponentName(this, ReplyService.class));
        status.setText("Notification access: " + (access ? "on" : "OFF")
                + "\nReplies to: " + (p.getString("only", "").isEmpty() ? "everyone" : "ONLY " + p.getString("only", ""))
                + "\nWhatsApp link in SMS: " + (Guard.smsText(p.getString("wa", "")).contains("wa.me") ? p.getString("wa", "") : "not set")
                + "\nService password: " + (p.getString("secret", "").isEmpty() ? "MISSING" : "saved") + "\n");
        toReturn.removeAllViews();
        TextView title = new TextView(this);
        title.setTextSize(18);
        toReturn.addView(title);
        SimpleDateFormat time = new SimpleDateFormat("d MMM, h:mm a", Locale.UK);
        for (Guard.Call m : MissedCalls.load(this)) {
            if (m.returned) continue;
            Button call = new Button(this);
            call.setText("Call " + (m.name.isEmpty() ? m.number : m.name) + "\nmissed " + time.format(new Date(m.at)));
            call.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + m.number))));
            toReturn.addView(call);
        }
        title.setText("Calls to return: " + (toReturn.getChildCount() - 1));
        log.setText("\n" + p.getString("log", "No activity yet"));
    }
}
