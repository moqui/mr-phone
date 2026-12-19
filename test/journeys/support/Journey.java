package journeys;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.*;

/**
 * A small runner for the story journeys on the host JVM.
 * - Each step is a static method. Its title starts with the scenario step id.
 * - Each step runs in a fresh class loader, so the app's static state (SimCallStore, the fake phone) starts empty, as
 *   after a force-stop.
 * - No sleeps, timed waits, retries or wall clock. A wait ends on an event: a drained queue or a finished receiver.
 * - expectFailure(id, reason, body): a known bug in the release. It passes only while the bug is there.
 *
 *   java -cp <classes> journeys.Journey <JourneyClass>... [--step <id>]...
 */
public final class Journey {
    public static final class Step {
        final String title, method;
        public Step(String title, String method) { this.title = title; this.method = method; }
        String id() { return title.split(" ", 2)[0]; }
    }

    public interface Body { void run() throws Exception; }

    /** A failed check: the only error that expectFailure accepts as the known bug. */
    public static final class Failed extends AssertionError {
        public Failed(String message) { super(message); }
    }

    public static void check(boolean ok, String what) { if (!ok) throw new Failed(what); }

    public static void same(Object expected, Object actual, String what) {
        if (!Objects.equals(expected, actual)) throw new Failed(what + ": expected <" + expected + "> but was <" + actual + ">");
    }

    public static void expectFailure(String id, String reason, Body body) throws Exception {
        try {
            body.run();
        } catch (Failed known) {
            System.out.println("    expected failure " + id + " (" + reason + "): " + known.getMessage());
            return;
        }
        throw new AssertionError(id + " now passes: the known bug is fixed. Remove expectFailure for this step. (" + reason + ")");
    }

    /**
     * Runs one static method of a journey in a new class loader: a new app process on the same phone storage, as
     * after a force-stop, a reboot or an app update.
     */
    public static void inNewProcess(Class<?> journey, String method, String argument) throws Exception {
        try (URLClassLoader loader = new URLClassLoader(classPath(), ClassLoader.getPlatformClassLoader())) {
            Method m = loader.loadClass(journey.getName()).getDeclaredMethod(method, String.class);
            m.setAccessible(true);
            m.invoke(null, argument);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause != null && cause.getClass().getName().equals(Failed.class.getName())) throw new Failed(cause.getMessage());
            if (cause instanceof Exception) throw (Exception) cause;
            throw new AssertionError(cause);
        }
    }

    public static void main(String[] args) throws Exception {
        List<String> classes = new ArrayList<>(), only = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--step")) only.add(args[++i]);
            else classes.add(args[i]);
        }
        URL[] path = classPath();
        int passed = 0, failed = 0;
        for (String name : classes) {
            Class<?> listing = Class.forName(name);
            Step[] steps = (Step[]) listing.getField("STEPS").get(null);
            for (Step step : steps) {
                if (!only.isEmpty() && !only.contains(step.id())) continue;
                try (URLClassLoader loader = new URLClassLoader(path, ClassLoader.getPlatformClassLoader())) {
                    Method m = loader.loadClass(name).getDeclaredMethod(step.method);
                    m.setAccessible(true);
                    m.invoke(null);
                    passed++;
                    System.out.println("ok " + simple(name) + " " + step.title);
                } catch (InvocationTargetException e) {
                    failed++;
                    System.out.println("not ok " + simple(name) + " " + step.title);
                    System.out.println("    " + e.getCause());
                    for (StackTraceElement at : e.getCause().getStackTrace()) {
                        if (at.getClassName().startsWith("jdk.internal") || at.getClassName().startsWith("java.lang.reflect")) break;
                        System.out.println("      at " + at);
                    }
                }
            }
        }
        System.out.println("# journeys: " + passed + " passed, " + failed + " failed");
        // The call store's worker thread does not end by itself: exit here.
        System.exit(failed > 0 || passed == 0 ? 1 : 0);
    }

    private static String simple(String name) { return name.substring(name.lastIndexOf('.') + 1); }

    private static URL[] classPath() throws Exception {
        String[] parts = System.getProperty("java.class.path").split(File.pathSeparator);
        URL[] urls = new URL[parts.length];
        for (int i = 0; i < parts.length; i++) urls[i] = new File(parts[i]).toURI().toURL();
        return urls;
    }
}
