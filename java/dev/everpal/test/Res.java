package dev.everpal.test;

/** Result of one run of one step. The worst status wins; a frozen result ignores late writes from a stuck thread. */
final class Res {
    static final String[] RANK = {"INFO", "PASS", "SKIP", "WARN", "FAIL"};
    private int status;
    private final StringBuilder detail = new StringBuilder();
    private boolean frozen;

    private synchronized void add(int s, String msg) {
        if (frozen) return;
        status = Math.max(status, s);
        if (detail.length() < 20000) detail.append(msg).append('\n');
    }
    void info(String m) { add(0, m); }
    void pass(String m) { add(1, m); }
    void skip(String m) { add(2, "SKIP: " + m); }
    void warn(String m) { add(3, "WARN: " + m); }
    void fail(String m) { add(4, "FAIL: " + m); }
    /** A person's answer: true = yes, false = no, null = skip. */
    void person(Boolean yes, String good, String bad) {
        if (yes == null) skip("not judged: " + good); else if (yes) pass("confirmed: " + good); else fail(bad);
    }
    /** Native text results: a line starting with "FAIL " is a failure. Returns true if there was none. */
    boolean nativeText(String t) {
        boolean ok = true;
        for (String l : t.split("\n")) {
            if (l.startsWith("FAIL ")) { fail(l.substring(5)); ok = false; } else if (!l.isEmpty()) info(l);
        }
        return ok;
    }
    synchronized String[] freeze() {
        frozen = true;
        return new String[]{RANK[status], detail.toString().trim()};
    }
}
