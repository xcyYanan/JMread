package com.local.litereader.perf;

import java.io.InterruptedIOException;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** One in-flight speculative transfer, with no speculative backlog. */
final class EarlyFetch {
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 3, TimeUnit.SECONDS,
            new SynchronousQueue<>(), task -> new Thread(task, "jmread-early-page"));
    EarlyFetch() { worker.allowCoreThreadTimeOut(true); }

    <T> Future<T> tryStart(Callable<T> task) {
        try { return worker.submit(task); }
        catch (RejectedExecutionException busy) { return null; }
    }

    private static void check(BooleanSupplier open) throws InterruptedIOException {
        if (!open.getAsBoolean() || Thread.currentThread().isInterrupted()) {
            throw new InterruptedIOException("Reader left");
        }
    }

    static <T> T consume(Future<T> early, Callable<T> regular, BooleanSupplier open) throws Exception {
        check(open);
        if (early != null) {
            try {
                T result = early.get();
                check(open);
                if (result != null) return result;
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Reader left");
            } catch (ExecutionException failed) {
                if (failed.getCause() instanceof Error) throw (Error) failed.getCause();
            } catch (CancellationException ignored) {
                // Only retry while the reader remains active.
            }
        }
        check(open);
        return regular.call();
    }
}
