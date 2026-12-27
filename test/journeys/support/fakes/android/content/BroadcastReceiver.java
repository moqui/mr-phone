package android.content;

import java.util.concurrent.CountDownLatch;

/** goAsync's result finishes on the receiver's own thread; a step waits for that event. */
public abstract class BroadcastReceiver {
    public int resultCode = -1;
    public final CountDownLatch finished = new CountDownLatch(1);
    public abstract void onReceive(Context context, Intent intent);
    public final int getResultCode() { return resultCode; }
    public final PendingResult goAsync() { return new PendingResult(); }
    public final class PendingResult { public void finish() { finished.countDown(); } }
}
