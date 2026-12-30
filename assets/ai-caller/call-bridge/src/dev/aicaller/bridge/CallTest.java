package dev.aicaller.bridge;

import android.media.*;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sound test for one call: answers only the allowed number, plays a prompt, listens, plays the caller's voice back.
 * The recording stays in memory and is never saved.
 * Usage: CallTest probe | CallTest now <prompt.pcm> | CallTest wait <last10digits> <prompt.pcm> <seconds>
 */
public final class CallTest {
    static final int RATE = 16000;

    public static void main(String[] a) {
        int code = 0;
        try {
            AudioManager am = Shell.audio();
            log("interceptable=" + AudioManager.class.getMethod("isPstnCallAudioInterceptable").invoke(am) + " mode=" + am.getMode());
            if (a[0].equals("now")) code = soundTest(am, read(a[1]), false);
            if (a[0].equals("wait")) code = waitAndTest(am, a[1], a[2], Integer.parseInt(a[3]));
        } catch (Throwable t) { t.printStackTrace(System.out); code = 1; }
        System.out.flush();
        System.exit(code);
    }

    static byte[] read(String path) throws Exception {
        byte[] b = new byte[(int) new File(path).length()];
        try (DataInputStream in = new DataInputStream(new FileInputStream(path))) { in.readFully(b); }
        return b;
    }

    /** Highest call state and its number across SIM slots: 0 idle, 1 ringing, 2 in call. */
    static String[] call() throws Exception {
        String d = Shell.run("dumpsys", "telephony.registry"), number = "";
        int state = 0;
        Matcher m = Pattern.compile("mCallState=(\\d)").matcher(d);
        while (m.find()) state = Math.max(state, Integer.parseInt(m.group(1)));
        m = Pattern.compile("mCallIncomingNumber=(\\S*)").matcher(d);
        while (m.find()) if (!m.group(1).isEmpty()) number = m.group(1);
        return new String[] {"" + state, number};
    }

    static boolean allowed(String number, String last10) {
        String digits = number.replaceAll("\\D", "");
        return last10.length() == 10 && digits.length() >= 10 && digits.endsWith(last10);
    }

    static int waitAndTest(AudioManager am, String last10, String prompt, int seconds) throws Exception {
        byte[] say = read(prompt);
        long end = System.currentTimeMillis() + seconds * 1000L;
        log("waiting for test call");
        while (true) {
            if (System.currentTimeMillis() > end) { log("no test call arrived"); return 2; }
            String[] c = call();
            if (c[0].equals("1") && allowed(c[1], last10)) break;
            Thread.sleep(500);
        }
        log("test number is ringing, answering");
        try { Shell.telecom().acceptRingingCall(); } catch (Throwable t) { log("answer function failed: " + t); }
        for (int i = 0; !call()[0].equals("2"); i++) {
            if (i > 24) { log("could not answer, state=" + call()[0]); return 3; }
            if (i == 8) { log("trying headset button"); Shell.run("input", "keyevent", "79"); }
            Thread.sleep(250);
        }
        Thread.sleep(1200);
        return soundTest(am, say, true);
    }

    /** Plays straight into the phone's in-call route; the framework's own injection helper misses it on this phone. */
    static AudioTrack speakTrack(AudioManager am, AudioFormat f) throws Exception {
        AudioDeviceInfo tx = null;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) if (d.getType() == AudioDeviceInfo.TYPE_TELEPHONY) tx = d;
        if (tx == null) throw new IllegalStateException("no call sound output");
        AudioTrack t = new AudioTrack.Builder().setAudioFormat(f).setBufferSizeInBytes(RATE * 2 / 5)
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build();
        if (!t.setPreferredDevice(tx)) throw new IllegalStateException("call sound output refused");
        return t;
    }

    static AudioFormat format(boolean out) {
        AudioFormat.Builder b = new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT);
        return (out ? b.setChannelMask(AudioFormat.CHANNEL_OUT_MONO) : b.setChannelMask(AudioFormat.CHANNEL_IN_MONO)).build();
    }

    static String writes() throws Exception {
        String d = Shell.run("dumpsys", "media.audio_flinger");
        int tx = d.indexOf("Output devices: 0x10000 ");
        Matcher m = Pattern.compile("Total writes: (\\d+)").matcher(d);
        return tx >= 0 && m.find(tx) ? m.group(1) : "?";
    }

    static int soundTest(AudioManager am, byte[] say, boolean playback) throws Exception {
        log("in call, mode=" + am.getMode() + " in-call writes before=" + writes());
        AudioTrack track = speakTrack(am, format(true));
        AudioRecord rec = (AudioRecord) AudioManager.class.getMethod("getCallDownlinkExtractionAudioRecord", AudioFormat.class).invoke(am, format(false));
        try {
            track.play();
            track.write(say, 0, say.length / 2 & ~1);
            AudioDeviceInfo r = track.getRoutedDevice();
            log("message went to device type " + (r == null ? "none" : r.getType()) + " (18 = the call), in-call writes=" + writes());
            track.write(say, say.length / 2 & ~1, say.length - (say.length / 2 & ~1));
            Thread.sleep(500);
            rec.startRecording();
            byte[] heard = new byte[RATE * 2 * 6];
            int n = 0;
            StringBuilder levels = new StringBuilder();
            while (n < heard.length) {
                int got = rec.read(heard, n, Math.min(RATE, heard.length - n));
                if (got <= 0) { log("read error " + got); break; }
                levels.append(' ').append(level(heard, n, got));
                n += got;
            }
            log("heard levels" + levels);
            if (playback) { log("playing back " + track.write(heard, 0, n)); Thread.sleep(1500); }
        } finally { rec.release(); track.release(); }
        log("DONE in-call writes after=" + writes());
        return 0;
    }

    static int level(byte[] b, int off, int len) {
        double sum = 0;
        for (int i = off; i + 1 < off + len; i += 2) { int s = (b[i] & 255) | (b[i + 1] << 8); sum += (double) s * s; }
        return (int) Math.sqrt(sum / Math.max(1, len / 2));
    }

    static void log(String s) { System.out.println(new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()) + " " + s); System.out.flush(); }
}
