package io.github.bittahbandit1.openhex;

/** What the setup is doing right now. Work writes it, the Setup screen reads it a few times a second. */
final class State {
    static volatile String task;                 // download, copy, build, or null when nothing runs
    static volatile String title = "", detail = "", error, note, qr;   // note: good news to show when a job is over
    static volatile long done, total;            // progress; total 0 = no measure yet
    static volatile long stepStart, stepDone;    // for the time estimate

    static void step(String t, String d) { title = t; detail = d; done = total = 0; stepStart = 0; }

    static void progress(long d, long t) {
        if (stepStart == 0 || d < stepDone) { stepStart = System.currentTimeMillis(); stepDone = d; }
        done = d; total = t;
    }

    /** "about 25 min left", once there is enough to judge by. */
    static String left() {
        long start = stepStart, ms = System.currentTimeMillis() - start, made = done - stepDone;
        if (start == 0 || ms < 20000 || made <= 0 || total <= 0) return "";
        long min = (total - done) * ms / made / 60000;
        return min < 1 ? "less than a minute left" : min < 90 ? "about " + min + " min left" : "about " + (min + 30) / 60 + " h left";
    }
}
