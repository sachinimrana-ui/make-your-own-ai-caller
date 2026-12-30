package dev.aicaller.bridge;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import java.io.BufferedReader;
import android.telecom.TelecomManager;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * Carries one call between the phone and the laptop over the USB debugging connection.
 * stdin lines: base64 of 16 kHz mono PCM, "!answer" or "!hangup". stdout lines: the caller's PCM. stderr: events.
 * Text, because adb on Windows alters raw bytes (0x1A closes the stream).
 * Usage: Bridge wait <last10digits|any> <seconds> | Bridge now (use the call that is already open)
 * "phone" as an extra last word: work with the AI Caller app on this phone instead of the laptop.
 */
public final class Bridge {
    private static volatile boolean answer, answered, stop;
    private static volatile AudioTrack track;
    private static InputStream from = System.in;
    private static PrintStream events = System.err, sound = System.out;
    private static boolean onPhone;
    private static TelecomManager telecom;

    public static void main(String[] a) {
        int code = 0;
        System.setOut(System.err); // framework messages must not mix with the sound
        try {
            AudioManager am = Shell.audio();
            telecom = Shell.telecom();
            onPhone = a[a.length - 1].equals("phone");
            if (!onPhone) startReader();
            else if (a[0].equals("now")) link();
            event("READY");
            if (a[0].equals("wait") ? ring(a[1], Integer.parseInt(a[2])) : CallTest.call()[0].equals("2")) carry(am);
            else event("NOCALL");
        } catch (Throwable t) { t.printStackTrace(); code = 1; }
        try { if (code != 0 || stop) hangUp(); } catch (Exception e) { event("hang up failed " + e); }
        System.exit(code);
    }

    static void startReader() {
        Thread in = new Thread(Bridge::readLaptop);
        in.setDaemon(true);
        in.start();
    }

    /** Wakes the app and lets only it in: it gets a one-time password in a broadcast that other apps cannot see. */
    static void link() throws Exception {
        byte[] r = new byte[16];
        new SecureRandom().nextBytes(r);
        String token = new java.math.BigInteger(1, r).toString(16);
        try (ServerSocket server = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(10_000);
            Shell.run("am", "broadcast", "--user", "0", "--receiver-foreground", "--include-stopped-packages", "-n", "dev.aicaller.app/.CallReceiver",
                "--ei", "port", "" + server.getLocalPort(), "--es", "token", token);
            for (int i = 0; i < 5; i++) {
                Socket s = server.accept();
                s.setSoTimeout(2000);
                s.setTcpNoDelay(true);
                try {
                    // Read byte by byte so nothing after the password is swallowed.
                    StringBuilder given = new StringBuilder();
                    for (int b; (b = s.getInputStream().read()) > 0 && b != '\n' && given.length() < 64; ) given.append((char) b);
                    if (MessageDigest.isEqual(given.toString().trim().getBytes(), token.getBytes())) {
                        s.setSoTimeout(0);
                        from = s.getInputStream();
                        events = sound = new PrintStream(s.getOutputStream(), true);
                        startReader();
                        return;
                    }
                } catch (java.io.IOException e) { System.err.println("rejected " + e); }
                s.close();
            }
        }
        throw new IllegalStateException("the app did not connect");
    }

    static boolean ring(String last10, int seconds) throws Exception {
        long end = System.currentTimeMillis() + seconds * 1000L;
        boolean told = false;
        while (!stop && System.currentTimeMillis() < end) {
            // Cheap check first; the full one starts a program each time.
            String[] c = told || telecom.isInCall() ? CallTest.call() : new String[] {"0", ""};
            if (c[0].equals("1") && (last10.equals("any") || CallTest.allowed(c[1], last10))) {
                if (!told) { if (onPhone) link(); event("RING " + c[1].replaceAll("[^+0-9]", "")); told = true; }
                if (answer) return pickUp();
            } else if (told) return false; // the caller gave up or somebody else picked up
            Thread.sleep(told ? 100 : 400);
        }
        return false;
    }

    static boolean pickUp() throws Exception {
        telecom.acceptRingingCall(); // only ever accepts a ringing call, so it cannot disturb one the coordinator has just taken
        for (int i = 0; i < 24; i++) {
            String state = CallTest.call()[0];
            if (state.equals("2")) return answered = true;
            if (i == 8 && state.equals("1")) Shell.run("input", "keyevent", "79");
            Thread.sleep(200);
        }
        return false;
    }

    static void carry(AudioManager am) throws Exception {
        AudioTrack t = CallTest.speakTrack(am, CallTest.format(true));
        AudioRecord rec = (AudioRecord) AudioManager.class.getMethod("getCallDownlinkExtractionAudioRecord", AudioFormat.class).invoke(am, CallTest.format(false));
        t.play();
        rec.startRecording();
        track = t;
        event("ACTIVE");
        Thread watch = new Thread(() -> {
            try { while (telecom.isInCall()) Thread.sleep(500); } catch (Exception e) { event("watch " + e); }
            event("ENDED");
            // Ends here so a blocked read or write cannot keep the program alive.
            System.exit(0);
        });
        watch.setDaemon(true);
        watch.start();
        byte[] b = new byte[640];
        while (!stop) {
            int n = rec.read(b, 0, b.length);
            if (n <= 0) throw new IllegalStateException("listening stopped " + n);
            sound.println(Base64.getEncoder().encodeToString(n == b.length ? b : Arrays.copyOf(b, n)));
            if (sound.checkError()) throw new IllegalStateException("the other side stopped listening");
        }
    }

    static void readLaptop() {
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(from));
            for (String s; ; ) {
                s = in.readLine();
                if (s == null) { event("laptop gone"); break; }
                s = s.trim();
                if (s.equals("!hangup")) break;
                if (s.equals("!answer")) { answer = true; continue; }
                byte[] b = Base64.getDecoder().decode(s);
                if (track != null) track.write(b, 0, b.length);
            }
        } catch (Exception e) { event("laptop " + e); }
        stop = true; // never leave a caller on a silent line
    }

    /** Only a call this program took: never one that a person answered. */
    static void hangUp() throws Exception { if ((answered || track != null) && CallTest.call()[0].equals("2")) Shell.run("input", "keyevent", "6"); }

    static void event(String s) { events.println("@" + s); if (onPhone) System.err.println(s.replaceAll("\\d(?=\\d{4})", "*")); }
}
