package ru.ytkab0bp.slicebeam.engine;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Callable;

/**
 * The one thread that is allowed to touch the native slicer.
 *
 * <p>libslic3r is not thread safe and a crash there cannot be caught: every call goes through this
 * queue, so there is never more than one operation in flight, and a request that has to wait finds the
 * engine busy instead of corrupting the plate.
 */
public final class EngineQueue {

    private final ExecutorService engine = Executors.newSingleThreadExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "orcam-engine");
            t.setDaemon(true);
            return t;
        }
    });

    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "orcam-engine-timer");
            t.setDaemon(true);
            return t;
        }
    });

    /** True while a long operation (slice) owns the thread. */
    private volatile boolean busy;

    public boolean isBusy() {
        return busy;
    }

    /** Runs a short operation on the engine thread and waits for it. */
    public <T> T call(long timeoutMs, Callable<T> task) throws Exception {
        Future<T> future = engine.submit(task);
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new EngineTimeoutException("engine did not answer in " + timeoutMs + " ms");
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw new RuntimeException(cause);
        }
    }

    /** Starts a long operation. The caller gets progress through the job object, not through this. */
    public void submitLong(Runnable task) {
        busy = true;
        engine.submit(() -> {
            try {
                task.run();
            } finally {
                busy = false;
            }
        });
    }

    public void schedule(long delayMs, Runnable task) {
        timer.schedule(task, delayMs, TimeUnit.MILLISECONDS);
    }

    public void shutdown() {
        engine.shutdownNow();
        timer.shutdownNow();
    }

    /** A wedged native call: the process has to go, nothing else can stop it. */
    public static class EngineTimeoutException extends Exception {
        public EngineTimeoutException(String message) {
            super(message);
        }
    }
}
