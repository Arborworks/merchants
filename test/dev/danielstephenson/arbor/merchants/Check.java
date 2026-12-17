package dev.danielstephenson.arbor.merchants;

/** Tiny assertions shared by the plain-main tests. */
final class Check {
    private Check() { }

    static int failures;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) {
            failures++;
        }
    }

    static void done(String name) {
        if (failures > 0) {
            System.out.println(name + ": " + failures + " failure(s)");
            System.exit(1);
        }
        System.out.println(name + ": PASS");
    }
}
