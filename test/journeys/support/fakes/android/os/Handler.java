package android.os;
import fake.Phone;
/** Posts to the fake main thread's queue, which a step drains. */
public class Handler {
    public Handler() {}
    public Handler(Looper l) {}
    public boolean post(Runnable r) { synchronized (Phone.now.main) { Phone.now.main.add(newTask(r, 0)); } return true; }
    public boolean postDelayed(Runnable r, long ms) { synchronized (Phone.now.main) { Phone.now.main.add(newTask(r, Math.max(1, ms))); } return true; }
    public void removeCallbacks(Runnable r) { synchronized (Phone.now.main) { Phone.now.main.removeIf(t -> t.run == r); } }
    private static Phone.Task newTask(Runnable r, long d) {
        try {
            java.lang.reflect.Constructor<Phone.Task> c = Phone.Task.class.getDeclaredConstructor(Runnable.class, long.class);
            c.setAccessible(true);
            return c.newInstance(r, d);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
}
