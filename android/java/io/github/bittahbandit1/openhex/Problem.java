package io.github.bittahbandit1.openhex;

/** Something the person can understand and act on. */
class Problem extends Exception {
    final String kind;
    Problem(String kind, String message) { super(message); this.kind = kind; }
    Problem(String message) { this("", message); }
}
