package dev.aicaller.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.Socket;
import java.util.ArrayDeque;
import java.util.Base64;

/**
 * One phone call taken by the AI. The voice page runs in a hidden WebView; the call's sound replaces its microphone,
 * and the assistant's voice goes back into the call through the call helper.
 */
final class CallSession {
    private static final String PAGE = Config.SERVICE + "/voice.html";
    private static final String URL_NOTES = Config.SERVICE + "/api/call-notes";
    private static final long SILENCE_MS = 45_000; // hang up on a dead line, it costs money

    private static final String SOUND_JS = """
        (() => {
          const ctx = new AudioContext({ sampleRate: 16000 });
          const code = `
            registerProcessor("from-phone", class extends AudioWorkletProcessor {
              constructor() { super(); this.q = []; this.at = 0; this.port.onmessage = (e) => { this.q.push(e.data); while (this.q.length > 15) { this.q.shift(); this.at = 0; } }; }
              process(_, [[o]]) { for (let i = 0; i < o.length; i++) { if (!this.q.length) break; o[i] = this.q[0][this.at++] / 32768; if (this.at >= this.q[0].length) { this.q.shift(); this.at = 0; } } return true; }
            });
            registerProcessor("to-phone", class extends AudioWorkletProcessor {
              constructor() { super(); this.b = new Int16Array(320); this.n = 0; }
              process([[x]]) { if (x) for (const s of x) { this.b[this.n++] = Math.max(-1, Math.min(1, s)) * 32767; if (this.n === 320) { this.port.postMessage(this.b.slice()); this.n = 0; } } return true; }
            });`;
          const ready = ctx.audioWorklet.addModule(URL.createObjectURL(new Blob([code], { type: "text/javascript" })));
          const silent = new GainNode(ctx, { gain: 0 });
          silent.connect(ctx.destination);
          document.querySelector("#audio").muted = true;
          let phone;
          window.fromPhone = (s) => phone?.port.postMessage(new Int16Array(Uint8Array.from(atob(s), (c) => c.charCodeAt(0)).buffer));
          navigator.mediaDevices.getUserMedia = async () => {
            await ready; await ctx.resume();
            phone = new AudioWorkletNode(ctx, "from-phone", { numberOfInputs: 0, outputChannelCount: [1] });
            const mic = ctx.createMediaStreamDestination();
            phone.connect(mic);
            return mic.stream;
          };
          const Peer = window.RTCPeerConnection;
          window.RTCPeerConnection = class extends Peer {
            constructor(...x) {
              super(...x);
              this.addEventListener("track", async ({ track }) => {
                await ready;
                const node = new AudioWorkletNode(ctx, "to-phone", { channelCount: 1, channelCountMode: "explicit" });
                node.port.onmessage = ({ data }) => Phone.voice(btoa(String.fromCharCode(...new Uint8Array(data.buffer))));
                ctx.createMediaStreamSource(new MediaStream([track])).connect(node).connect(silent);
              });
            }
          };
          const status = document.querySelector("#status");
          new MutationObserver(() => Phone.status(status.textContent)).observe(status, { childList: true, characterData: true, subtree: true });
        })();""";

    private final Context c;
    private final int port;
    private final String token, secret;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> voice = new ArrayDeque<>(); // 20 ms pieces waiting to go into the call
    private WebView web;
    private PowerManager.WakeLock awake;
    private volatile PrintStream toHelper;
    private volatile boolean active, closed;
    private volatile long lastSound;
    private boolean pageReady, wanted, connected; // main thread only
    private long rangAt, activeAt;
    private String number = "";
    private volatile boolean rang; // false only for a test on a call that was already open

    CallSession(Context c, int port, String token) {
        this.c = c;
        this.port = port;
        this.token = token;
        this.secret = ReplyService.prefs(c).getString("secret", "");
    }

    void start() { // main thread
        awake = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aicaller:call");
        awake.acquire(8 * 60 * 1000L);
        rangAt = System.currentTimeMillis();
        web = new WebView(c);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setMediaPlaybackRequiresUserGesture(false);
        web.addJavascriptInterface(this, "Phone");
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; } // our page only
            @Override public void onPageFinished(WebView v, String url) {
                if (pageReady || !PAGE.equals(url)) return;
                pageReady = true;
                v.evaluateJavascript(SOUND_JS, x -> connect());
            }
        });
        web.loadUrl(PAGE);
        new Thread(this::listen, "call-listen").start();
    }

    private void listen() {
        String why = "the call helper stopped";
        try (Socket s = new Socket(InetAddress.getByName("127.0.0.1"), port)) {
            s.setTcpNoDelay(true);
            PrintStream out = new PrintStream(s.getOutputStream(), true);
            out.println(token);
            toHelper = out;
            new Thread(this::speak, "call-speak").start();
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream()));
            for (String l; (l = in.readLine()) != null; ) {
                if (!l.startsWith("@")) { hear(l); continue; }
                if (l.startsWith("@RING")) { number = l.substring(5).trim(); rang = true; want(); }
                if (l.equals("@ACTIVE")) { activeAt = lastSound = System.currentTimeMillis(); active = true; want(); }
                if (l.equals("@ENDED") || l.equals("@NOCALL")) { why = l.substring(1); break; }
            }
        } catch (Exception e) {
            why = "helper connection: " + e;
        }
        finish(why);
    }

    private void hear(String pcm) {
        if (closed) return;
        if (loud(pcm, 300)) lastSound = System.currentTimeMillis();
        ui.post(() -> { if (web != null) web.evaluateJavascript("fromPhone('" + pcm + "')", null); });
    }

    /** Sends the voice at real speed; a hold-up is caught up by dropping silence. */
    private void speak() {
        long next = System.currentTimeMillis();
        try {
            while (!closed) {
                for (long now = System.currentTimeMillis(); next <= now; next += 20) {
                    String piece = null;
                    synchronized (voice) { if (active) piece = voice.poll(); }
                    if (piece != null) toHelper.println(piece);
                }
                if (active && System.currentTimeMillis() - lastSound > SILENCE_MS) finish("line silent, hung up");
                Thread.sleep(10);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean loud(String pcm, int limit) {
        byte[] b = Base64.getDecoder().decode(pcm);
        double sum = 0;
        for (int i = 0; i + 1 < b.length; i += 2) { int v = (b[i] & 255) | (b[i + 1] << 8); sum += (double) v * v; }
        return Math.sqrt(sum / Math.max(1, b.length / 2)) > limit;
    }

    @JavascriptInterface
    public void voice(String pcm) {
        boolean quiet = !loud(pcm, 60);
        if (!quiet) lastSound = System.currentTimeMillis();
        synchronized (voice) {
            // The greeting is held until the line is open.
            if (!quiet || (active && voice.size() <= 10)) voice.add(pcm);
        }
    }

    @JavascriptInterface
    public void status(String s) {
        ui.post(() -> {
            if (closed || s.startsWith("Connecting")) return;
            if (!s.startsWith("Connected")) { finish("voice service: " + s); return; }
            connected = true;
            if (!active) ui.postDelayed(() -> { if (!closed) new Thread(() -> toHelper.println("!answer")).start(); },
                    Math.max(0, rangAt + Config.ANSWER_AFTER_MS - System.currentTimeMillis()));
        });
    }

    private void want() { ui.post(() -> { if (!wanted) { wanted = true; connect(); } }); }

    private void connect() {
        if (!pageReady || !wanted || connected || web == null) return;
        web.evaluateJavascript("window.caller=" + JSONObject.quote(number) + ";document.querySelector('#password').value=" + JSONObject.quote(secret) + ";document.querySelector('#start').click()", null);
        ui.postDelayed(() -> { if (!connected) finish("voice service did not connect, call left ringing"); }, 25_000);
    }

    private void finish(String why) {
        ui.post(() -> {
            if (closed) return;
            closed = true;
            boolean taken = active;
            active = false;
            new Thread(() -> { if (toHelper != null) toHelper.println("!hangup"); }).start();
            long seconds = taken ? (System.currentTimeMillis() - activeAt) / 1000 : 0;
            // Reads the captions, then ends the paid session.
            web.evaluateJavascript("(() => { const t = [...document.querySelectorAll('#talk p')].map((p) => p.textContent).join('\\n'); const s = document.querySelector('#stop'); if (!s.hidden) s.click(); return t; })()", v -> {
                ui.postDelayed(() -> { web.destroy(); web = null; }, 1500);
                new Thread(() -> { try { report(why, taken, seconds, v); } finally { if (awake.isHeld()) awake.release(); } }).start();
            });
        });
    }

    private void report(String why, boolean taken, long seconds, String quoted) {
        if (!taken) { ReplyService.log(c, "AI did not take the call: " + why); return; }
        String talk = "";
        try { talk = new JSONArray("[" + quoted + "]").optString(0, ""); } catch (Exception e) { ReplyService.log(c, "Captions not read: " + e); }
        int heard = 0, said = 0; // counts only; the words are not kept on the phone
        for (String l : talk.split("\n")) { int n = l.trim().split("\\s+").length - 1; if (l.startsWith("You:")) heard += n; else said += n; }
        ReplyService.log(c, "AI took a call, " + seconds + " s, heard " + heard + " words, said " + said + ", " + why);
        try {
            JSONObject body = new JSONObject().put("number", number).put("at", activeAt).put("seconds", seconds)
                    .put("transcript", talk.substring(0, Math.min(talk.length(), 30_000))).put("test", !rang || (!Config.OWN_NUMBER.isEmpty() && number.endsWith(Config.OWN_NUMBER)));
            for (int i = 1; ; i++) {
                try {
                    ReplyService.post(URL_NOTES, secret, body);
                    ReplyService.log(c, "Call notes saved");
                    return;
                } catch (Exception e) {
                    ReplyService.log(c, "Call notes try " + i + " failed: " + e);
                    if (i == 5) return;
                    Thread.sleep(10_000L * i);
                }
            }
        } catch (Exception e) {
            ReplyService.log(c, "Call notes not saved: " + e);
        }
    }
}
