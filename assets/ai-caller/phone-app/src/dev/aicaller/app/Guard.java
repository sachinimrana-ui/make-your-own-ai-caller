package dev.aicaller.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Rules of the bot: never answer itself, and which calls still need a call back. Plain Java, so build.sh can test it without a phone. */
final class Guard {
    static final int MAX_REPLIES = 10;
    static final long WINDOW_MS = 10 * 60 * 1000;
    static final long PAUSE_MS = 12 * 60 * 60 * 1000L;

    private Guard() {}

    /** WhatsApp puts our own reply back in the notification, with a sender named "You" (or its translation). */
    static boolean isOwn(String sender, String self, String text, List<String> sent) {
        return sender == null || sender.isBlank() || sender.equalsIgnoreCase("You")
                || (self != null && sender.equalsIgnoreCase(self)) || sent.contains(text.trim());
    }

    static boolean listed(String names, String sender) {
        return Arrays.stream(names.split(",")).anyMatch(n -> !n.isBlank() && n.trim().equalsIgnoreCase(sender.trim()));
    }

    static final class Call {
        final String number, name;
        final int type, seconds; // type as in Android's call list: 1 in, 2 out, 3 missed, 5 rejected
        final long at;
        boolean returned;

        Call(String number, String name, int type, long at, int seconds) {
            this.number = number == null ? "" : number.replaceAll("[ ()-]", "");
            this.name = name == null ? "" : name;
            this.type = type;
            this.at = at;
            this.seconds = seconds;
        }
    }

    /** Latest missed call per caller; returned = we have spoken since. Input is newest first. Hidden numbers and short codes are left out. */
    static List<Call> missed(List<Call> newestFirst, String ignore) {
        List<Call> out = new ArrayList<>();
        Set<String> spoken = new HashSet<>(), listed = new HashSet<>();
        for (Call c : newestFirst) {
            if (!c.number.matches("\\+?[0-9]{7,15}") || listed(ignore, c.name)) continue;
            String key = c.number.substring(Math.max(0, c.number.length() - 10));
            if ((c.type == 1 || c.type == 2) && c.seconds > 0) spoken.add(key);
            if ((c.type == 3 || c.type == 5) && listed.add(key)) {
                c.returned = spoken.contains(key);
                out.add(c);
            }
        }
        return out;
    }

    /** The missed-call text; the link is left out until the WhatsApp number is saved. */
    static String smsText(String whatsapp) {
        return Config.BUSINESS + ": Sorry we missed your call. Please WhatsApp your name, company and requirement"
                + (whatsapp.matches(Config.LOCAL_MOBILE) ? ": https://wa.me/" + Config.COUNTRY_CODE + whatsapp : " to this number and we will help you.")
                + (Config.OFFICE_PHONE.isEmpty() ? "" : " Office " + Config.OFFICE_PHONE);
    }

    public static void main(String[] a) {
        List<String> sent = List.of("Hello, how can we help?");
        check(isOwn("You", null, "x", sent), "WhatsApp's own label");
        check(isOwn(null, null, "x", sent), "no sender");
        check(isOwn("Asha", "Asha", "x", sent), "own profile name");
        check(isOwn("\u0906\u092a", null, "Hello, how can we help? ", sent), "own text under a translated label");
        check(!isOwn("client one", "You", "I need a quote", sent), "a real client is answered");
        check(listed("client one, Mum", "Client One") && !listed("", "client one") && !listed("client", "client one"), "name lists");
        List<Call> m = missed(List.of(
                new Call("9000011111", "", 2, 50, 30), new Call("+919000011111", "", 3, 40, 0), // called back
                new Call("9000022222", "", 2, 30, 0), new Call("+91 90000 22222", "A", 5, 20, 0), // tried, not answered
                new Call("9000022222", "A", 3, 10, 0), new Call("", "", 3, 9, 0), new Call("121", "", 3, 8, 0),
                new Call("9000033333", "Mum", 3, 7, 0), new Call("9000044444", "", 1, 5, 60)), "mum");
        check(m.size() == 2 && m.get(0).returned && !m.get(1).returned && m.get(1).at == 20, "calls to return");
        check(smsText("9000012345").contains("https://wa.me/" + Config.COUNTRY_CODE + "9000012345") && smsText("9000012345").length() <= 160, "text with link");
        check(!smsText("").contains("wa.me") && smsText("").length() <= 160, "text without link");
        System.out.println("guard tests passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
