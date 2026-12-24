package club.touchtech.openmemeband.data;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.Stream;
import kotlinx.coroutines.AbstractTimeSource;
import kotlinx.coroutines.Dispatchers;

/**
 * The clock that delay() goes by in the background, for the app and for the {@link SimulatedBand} alike. It is the real one, moved ahead
 * whenever nobody works and all there is to do is wait: a test would be asleep for most of its time otherwise.
 *
 * <p>In Java, because Kotlin can't reach what kotlinx.coroutines keeps to itself: AbstractTimeSource, which it has for its own tests.
 */
public final class DelayClock extends AbstractTimeSource {
    private static final DelayClock CLOCK = new DelayClock();

    private final AtomicLong skipped = new AtomicLong();

    /** Who is asleep by this clock, and until when. */
    private final Map<Thread, Long> asleep = new ConcurrentHashMap<>();

    private DelayClock() {}

    /** To be called before the app starts: who is asleep by then would not hear that the clock moved. */
    public static void install() throws ReflectiveOperationException {
        var field = Class.forName("kotlinx.coroutines.AbstractTimeSourceKt").getDeclaredField("timeSource");
        field.setAccessible(true);
        field.set(null, CLOCK);
    }

    /** In nanoseconds, from nowhere in particular. */
    public static long now() {
        return CLOCK.nanoTime();
    }

    /** Lets {@code ms} go by in the background. */
    public static void giveTime(long ms) throws ReflectiveOperationException, InterruptedException {
        long end = now() + ms * 1_000_000;
        while (now() < end) {
            // One piece of work can hand over to another just as nobody looks: it takes three looks with nothing going on.
            for (int quiet = 0; quiet < 3 && now() < end; ) {
                Thread.sleep(1);
                quiet = CLOCK.atWork() ? 0 : quiet + 1;
            }
            CLOCK.skipTo(CLOCK.asleep.values().stream().reduce(end, Math::min));
        }
    }

    /** As Thread.sleep, by this clock. */
    public static void sleep(long ms) {
        long end = now() + ms * 1_000_000;
        while (now() < end) CLOCK.parkNanos(CLOCK, end - now());
    }

    private void skipTo(long time) {
        skipped.addAndGet(Math.max(time - nanoTime(), 0));
        asleep.keySet().forEach(LockSupport::unpark);
    }

    private boolean atWork() throws ReflectiveOperationException {
        long now = nanoTime();
        if (asleep.values().stream().anyMatch(until -> until <= now)) return true;
        // What Default and IO share says of itself: "[…, global CPU queue size = 0, global blocking queue size = 0, …, CPUs acquired = 0}]".
        var field = Dispatchers.getDefault().getClass().getSuperclass().getDeclaredField("coroutineScheduler");
        field.setAccessible(true);
        String shared = field.get(Dispatchers.getDefault()).toString();
        if (Stream.of("CPU queue size = 0,", "blocking queue size = 0,", "CPUs acquired = 0}").anyMatch(rest -> !shared.contains(rest))) return true;
        // Robolectric gives each Android a group of threads. One that waits for another, or for the band to say something, isn't at work.
        var threads = new Thread[1_000];
        Thread.currentThread().getThreadGroup().enumerate(threads);
        return Stream.of(threads).anyMatch(it -> it != null && it != Thread.currentThread() && it.getState() == Thread.State.RUNNABLE);
    }

    @Override public long nanoTime() {
        return System.nanoTime() + skipped.get();
    }

    @Override public long currentTimeMillis() {
        return System.currentTimeMillis();
    }

    @Override public void parkNanos(Object blocker, long nanos) {
        // Without an end it is Long.MAX_VALUE.
        asleep.put(Thread.currentThread(), nanoTime() + Math.min(nanos, Long.MAX_VALUE / 2));
        LockSupport.parkNanos(blocker, nanos);
        asleep.remove(Thread.currentThread());
    }

    @Override public void unpark(Thread thread) {
        // It is up from now on, even if a busy computer lets it wait its turn.
        asleep.replace(thread, nanoTime());
        LockSupport.unpark(thread);
    }

    @Override public Runnable wrapTask(Runnable block) {
        return block;
    }

    @Override public void trackTask() {}

    @Override public void unTrackTask() {}

    @Override public void registerTimeLoopThread() {}

    @Override public void unregisterTimeLoopThread() {}
}
