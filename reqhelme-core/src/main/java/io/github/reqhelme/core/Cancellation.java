package io.github.reqhelme.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * One-shot cancellation signal for a logical operation.
 *
 * <p>The first {@link #cancel(CancellationReason)} wins atomically; callbacks run exactly once,
 * on the cancelling thread. Callbacks must be short and non-blocking (e.g. abort a transport
 * call, close a stream, complete a future). Callbacks registered after cancellation run
 * immediately on the registering thread.
 *
 * <p>Requesting cancellation is not the same as confirmed termination of remote or transport work.
 */
public final class Cancellation {

    private static final System.Logger LOG = System.getLogger(Cancellation.class.getName());

    private final AtomicReference<CancellationReason> reason = new AtomicReference<>();
    private List<Runnable> callbacks = new ArrayList<>(4); // guarded by this; null once fired

    /**
     * Requests cancellation.
     *
     * @return {@code true} if this call won; {@code false} if already cancelled
     */
    public boolean cancel(CancellationReason cancellationReason) {
        if (!reason.compareAndSet(null, cancellationReason)) {
            return false;
        }
        List<Runnable> toRun;
        synchronized (this) {
            toRun = callbacks;
            callbacks = null;
        }
        if (toRun != null) {
            for (Runnable callback : toRun) {
                runSafely(callback);
            }
        }
        return true;
    }

    public boolean isCancelled() {
        return reason.get() != null;
    }

    /** The winning reason, or {@code null} when not cancelled. */
    public CancellationReason reason() {
        return reason.get();
    }

    /** Registers a callback to run on cancellation (immediately if already cancelled). */
    public Registration onCancel(Runnable callback) {
        synchronized (this) {
            if (callbacks != null) {
                callbacks.add(callback);
                return () -> {
                    synchronized (Cancellation.this) {
                        if (callbacks != null) {
                            callbacks.remove(callback);
                        }
                    }
                };
            }
        }
        runSafely(callback);
        return Registration.NOOP;
    }

    private static void runSafely(Runnable callback) {
        try {
            callback.run();
        } catch (RuntimeException | Error e) {
            if (e instanceof VirtualMachineError vme) {
                throw vme;
            }
            LOG.log(System.Logger.Level.WARNING, "Cancellation callback failed", e);
        }
    }
}
