package android.os;
public final class Looper {
    private static final Looper MAIN = new Looper();
    public static Looper getMainLooper() { return MAIN; }
    /** The test thread is the main thread; other threads have no looper. */
    public static Looper myLooper() { return Thread.currentThread() == MAIN_THREAD ? MAIN : null; }
    private static final Thread MAIN_THREAD = Thread.currentThread();
}
