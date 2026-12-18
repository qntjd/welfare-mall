package com.example.mall;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;


public final class ConcurrentRunner {

    private ConcurrentRunner() {
    }

    public record Result<T>(List<T> values, long elapsedMs) {
    }

    public static <T> Result<T> run(int n, IntFunction<T> task) {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.apply(idx);
                }));
            }
            ready.await();
            long t0 = System.nanoTime();
            start.countDown();
            List<T> values = new ArrayList<>();
            for (Future<T> f : futures) {
                values.add(f.get());
            }
            long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
            return new Result<>(values, elapsedMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } finally {
            pool.shutdownNow();
        }
    }
}
