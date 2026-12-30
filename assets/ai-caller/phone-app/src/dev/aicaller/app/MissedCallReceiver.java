package dev.aicaller.app;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.telephony.SmsManager;
import android.telephony.TelephonyManager;

/** Optional: one SMS to a missed caller, inviting them to write on WhatsApp. Off by default. */
public class MissedCallReceiver extends BroadcastReceiver {
    static final String[] NEEDS = {Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.SEND_SMS};
    private static final long ONCE_PER_MS = 24 * 60 * 60 * 1000L;

    @Override
    public void onReceive(Context c, Intent i) {
        SharedPreferences p = ReplyService.prefs(c);
        String state = i.getStringExtra(TelephonyManager.EXTRA_STATE);
        String number = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
        // Kept in storage because the app can be closed between the ring and the hang-up.
        if (TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
            if (number != null) p.edit().putString("ringing", number).commit();
        } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
            p.edit().remove("ringing").commit(); // answered
        } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(state)) {
            MissedCalls.sync(c);
            String missed = p.getString("ringing", null);
            p.edit().remove("ringing").commit();
            if (missed == null || !p.getBoolean("calls", false)) return;
            // Local mobiles only: no landlines, company short codes or paid international texts.
            if (!missed.replaceAll("[ -]", "").matches("(\\+" + Config.COUNTRY_CODE + "|0)?" + Config.LOCAL_MOBILE)) return;
            String key = "sms:" + missed;
            if (System.currentTimeMillis() - p.getLong(key, 0) < ONCE_PER_MS) return;
            p.edit().putLong(key, System.currentTimeMillis()).commit();
            try {
                SmsManager sms = c.getSystemService(SmsManager.class)
                        .createForSubscriptionId(SmsManager.getDefaultSmsSubscriptionId());
                sms.sendTextMessage(missed, null, Guard.smsText(p.getString("wa", "")), null, null);
                ReplyService.log(c, "Missed call: SMS sent to " + missed);
            } catch (RuntimeException e) {
                ReplyService.log(c, "Missed call: SMS failed for " + missed + ": " + e);
            }
        }
    }
}
