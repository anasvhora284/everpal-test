package dev.everpal.test;

final class Step {
    interface Body { void run(Main m, Res r) throws Exception; }
    final String id, title;
    /** Seconds; 0 = waits for a person, no timeout. */
    final int timeout;
    final Body body;
    Step(String id, String title, int timeout, Body body) { this.id = id; this.title = title; this.timeout = timeout; this.body = body; }
}
