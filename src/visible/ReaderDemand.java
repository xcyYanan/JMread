package com.local.litereader.perf;

import java.util.Comparator;
import java.util.Set;
import java.io.InterruptedIOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Callable;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** Two workers, with at most one claimed by queued or running speculative work. */
public final class ReaderDemand extends ThreadPoolExecutor {
    private static final ThreadLocal<Job> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> FIRST = new ThreadLocal<>();

    static boolean onScreen() {
        Job job = CURRENT.get();
        return FIRST.get() == Boolean.TRUE || (job != null && job.visible);
    }
    static boolean readerJob() { return CURRENT.get() != null || FIRST.get() == Boolean.TRUE; }

    static byte[] firstPage(Callable<byte[]> transfer) throws Exception {
        FIRST.set(Boolean.TRUE);
        try { return transfer.call(); }
        finally { FIRST.remove(); }
    }

    private static final Comparator<Runnable> ORDER = Comparator
            .comparingInt((Runnable task) -> ((Job) task).target ? -1 : ((Job) task).visible ? 0 : 1)
            .thenComparingLong(task -> ((Job) task).order);
    private final AtomicBoolean prefetchTaken = new AtomicBoolean();
    private final AtomicLong ordinal = new AtomicLong();
    private volatile Seek seek = new Seek(-1);

    private static final class Seek {
        final int anchor;
        Seek(int anchor) { this.anchor = anchor; }
        boolean keep(int page) { return anchor < 0 || page < 0 || (page >= anchor - 5 && (long)page < (long)anchor + 35); }
    }

    /** Deliberately unstarted old-window requests are not image failures. */
    public static final class Skipped extends InterruptedIOException {
        public Skipped() { super("Page was superseded by a jump"); }
    }
    public static boolean skipped(Throwable error) { return error instanceof Skipped; }

    private ReaderDemand() {
        super(2, 2, 15, TimeUnit.SECONDS, new PriorityBlockingQueue<>(12, ORDER));
        allowCoreThreadTimeOut(true);
    }

    public static ExecutorService create() { return new ReaderDemand(); }

    public static boolean offer(ExecutorService executor, Runnable task, int page, boolean visible) {
        return offer(executor, task, page, visible, null);
    }

    public static boolean offer(ExecutorService executor, Runnable task, int page, boolean visible, Set<Integer> pending) {
        if (executor instanceof ReaderDemand) {
            return ((ReaderDemand) executor).enqueue(task, page, visible, pending);
        }
        try { executor.execute(task); return true; }
        catch (RejectedExecutionException closed) { return false; }
    }

    @Override public void execute(Runnable task) {
        if (!enqueue(task, -1, true, null)) throw new RejectedExecutionException("Reader has closed");
    }

    private boolean enqueue(Runnable task, int page, boolean visible, Set<Integer> pending) {
        if (!visible && !prefetchTaken.compareAndSet(false, true)) return false;
        var job = new Job(task, page, visible, pending);
        try {
            super.execute(job);
            return true;
        } catch (RejectedExecutionException rejected) {
            if (job.speculative) prefetchTaken.set(false);
            return false;
        }
    }

    public static void prioritize(ExecutorService executor, int page) {
        if (executor instanceof ReaderDemand) ((ReaderDemand) executor).promote(page);
    }

    public static void seek(ExecutorService executor, int page) {
        if (executor instanceof ReaderDemand) ((ReaderDemand) executor).retarget(page);
    }

    private void retarget(int page) {
        var next = new Seek(page);
        seek = next;
        for (Runnable runnable : getQueue()) {
            Job job = (Job) runnable;
            if (!next.keep(job.page) && getQueue().remove(job)) job.drop();
            else if ((job.page == page) != job.target && getQueue().remove(job)) {
                job.target = job.page == page;
                if (job.target) job.visible = true;
                try { super.execute(job); } catch (RejectedExecutionException closing) { job.drop(); }
            }
        }
    }

    private void promote(int page) {
        for (Runnable runnable : getQueue()) {
            Job job = (Job) runnable;
            if (job.page == page && !job.visible && getQueue().remove(job)) {
                job.visible = true;
                job.order = ordinal.getAndIncrement();
                try { super.execute(job); }
                catch (RejectedExecutionException closing) { job.drop(); }
                return;
            }
        }
    }

    private final class Job implements Runnable {
        final Runnable task;
        final int page;
        final boolean speculative;
        final Seek atEnqueue;
        final Set<Integer> pending;
        volatile boolean visible;
        volatile boolean target;
        volatile long order;
        Job(Runnable task, int page, boolean visible, Set<Integer> pending) {
            this.task = task;
            this.page = page;
            this.visible = visible;
            this.pending = pending;
            atEnqueue = seek;
            target = page >= 0 && page == atEnqueue.anchor;
            speculative = !visible;
            order = ordinal.getAndIncrement();
        }
        @Override public void run() {
            Seek now = seek;
            if (now != atEnqueue && !now.keep(page)) { drop(); return; }
            CURRENT.set(this);
            try { task.run(); }
            finally { CURRENT.remove(); if (speculative) prefetchTaken.set(false); }
        }
        void drop() {
            if (pending != null) pending.remove(page);
            if (speculative) prefetchTaken.set(false);
        }
    }
}
