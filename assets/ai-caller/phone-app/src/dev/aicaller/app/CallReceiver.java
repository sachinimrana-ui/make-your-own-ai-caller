package dev.aicaller.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** The call helper (call-bridge, running as the shell user) says a call is ringing. The manifest lets only the shell send this. */
public class CallReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        int port = i.getIntExtra("port", 0);
        String token = i.getStringExtra("token");
        if (port <= 0 || token == null || !ReplyService.prefs(c).getBoolean("ai", false)) return;
        new CallSession(c.getApplicationContext(), port, token).start();
    }
}
