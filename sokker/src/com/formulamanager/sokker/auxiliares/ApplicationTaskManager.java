package com.formulamanager.sokker.auxiliares;

import java.util.Calendar;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Owns every application background task and ties its lifetime to the web context.
 */
public final class ApplicationTaskManager {
    private static final Object LOCK = new Object();
    private static final long SHUTDOWN_TIMEOUT_SECONDS = 30L;
    private static ExecutorService workers;
    private static ScheduledExecutorService scheduler;
    private static boolean stopping = true;

    private ApplicationTaskManager() {
    }

    public static void start() {
        synchronized (LOCK) {
            if (!stopping || workers != null || scheduler != null) {
                throw new IllegalStateException("Application task manager is already started");
            }
            workers = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS,
                    new LinkedBlockingQueue<Runnable>(100), namedThreadFactory("sokker-background-"),
                    new ThreadPoolExecutor.AbortPolicy());
            scheduler = new ScheduledThreadPoolExecutor(1, namedThreadFactory("sokker-scheduler-"));
            stopping = false;
        }
    }

    public static boolean submit(Runnable task) {
        if (task == null) {
            throw new IllegalArgumentException("task is required");
        }
        synchronized (LOCK) {
            if (stopping || workers == null) {
                return false;
            }
            try {
                workers.execute(task);
                return true;
            } catch (RejectedExecutionException e) {
                return false;
            }
        }
    }

    /**
     * Runs the task daily at 08:00 local server time. The next execution is
     * calculated after each run so daylight-saving changes are respected.
     */
    public static boolean scheduleDailyAtEight(final Runnable task) {
        if (task == null) {
            throw new IllegalArgumentException("task is required");
        }
        synchronized (LOCK) {
            if (stopping || scheduler == null) {
                return false;
            }
            scheduleNextDailyRun(task);
            return true;
        }
    }

    private static void scheduleNextDailyRun(final Runnable task) {
        if (stopping || scheduler == null || scheduler.isShutdown()) {
            return;
        }
        Calendar next = Calendar.getInstance();
        next.set(Calendar.HOUR_OF_DAY, 8);
        next.set(Calendar.MINUTE, 0);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);
        if (!next.getTime().after(new Date())) {
            next.add(Calendar.DAY_OF_MONTH, 1);
        }
        long delay = Math.max(0L, next.getTimeInMillis() - System.currentTimeMillis());
        scheduler.schedule(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!isStopping()) {
                        task.run();
                    }
                } finally {
                    synchronized (LOCK) {
                        scheduleNextDailyRun(task);
                    }
                }
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    private static boolean isStopping() {
        synchronized (LOCK) {
            return stopping;
        }
    }

    /**
     * Stops accepting work, interrupts active work and waits for both pools.
     *
     * @return true only when every application worker has terminated.
     */
    public static boolean shutdown() {
        ExecutorService currentWorkers;
        ScheduledExecutorService currentScheduler;
        synchronized (LOCK) {
            if (stopping && workers == null && scheduler == null) {
                return true;
            }
            stopping = true;
            currentWorkers = workers;
            currentScheduler = scheduler;
        }

        if (currentScheduler != null) {
            currentScheduler.shutdownNow();
        }
        if (currentWorkers != null) {
            currentWorkers.shutdownNow();
        }

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(SHUTDOWN_TIMEOUT_SECONDS);
        boolean schedulerStopped = awaitTermination(currentScheduler, deadline);
        boolean workersStopped = awaitTermination(currentWorkers, deadline);
        boolean terminated = schedulerStopped && workersStopped;
        synchronized (LOCK) {
            if (terminated) {
                workers = null;
                scheduler = null;
            }
        }
        if (!terminated) {
            System.err.println("Application background tasks did not stop within "
                    + SHUTDOWN_TIMEOUT_SECONDS + " seconds");
        }
        return terminated;
    }

    private static boolean awaitTermination(java.util.concurrent.ExecutorService executor, long deadline) {
        if (executor == null) {
            return true;
        }
        long remaining = deadline - System.nanoTime();
        if (remaining <= 0L) {
            return executor.isTerminated();
        }
        try {
            return executor.awaitTermination(remaining, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static ThreadFactory namedThreadFactory(final String prefix) {
        final AtomicInteger sequence = new AtomicInteger();
        return new ThreadFactory() {
            @Override
            public Thread newThread(Runnable task) {
                Thread thread = new Thread(task, prefix + sequence.incrementAndGet());
                thread.setDaemon(false);
                return thread;
            }
        };
    }
}
