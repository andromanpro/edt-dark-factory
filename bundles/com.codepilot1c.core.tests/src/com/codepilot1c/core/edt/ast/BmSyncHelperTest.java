// SPDX-License-Identifier: AGPL-3.0-only
package com.codepilot1c.core.edt.ast;

import static org.junit.Assert.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class BmSyncHelperTest {
    @Test(timeout = 5000) public void nativeNotificationThatNeverArrivesCannotBlockTheToolOrClaimSuccess() throws Exception {
        var exited = new CountDownLatch(1);
        assertFalse(BmSyncHelper.awaitDerived(200, () -> {
            try {
                new CountDownLatch(1).await();
                return true;
            } finally {
                exited.countDown();
            }
        }));
        assertTrue("native reader was interrupted", exited.await(2, TimeUnit.SECONDS));
        assertTrue(BmSyncHelper.awaitDerived(1000, () -> true));
    }

    @Test(timeout = 5000) public void blockedWriterLeavesCapacityForTheNotificationOnASingleWorkerPool() throws Exception {
        var pool = new ForkJoinPool(1);
        try {
            assertTrue(pool.submit(() -> {
                var ready = new CountDownLatch(1);
                pool.execute(ready::countDown);
                return BmSyncHelper.awaitDerived(2000, () -> ready.await(1500, TimeUnit.MILLISECONDS));
            }).get(4, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test public void zeroBudgetNeverStartsAReaderAndFailuresStayVisible() throws Exception {
        var called = new AtomicBoolean();
        assertFalse(BmSyncHelper.awaitDerived(0, () -> { called.set(true); return true; }));
        assertFalse(called.get());
        assertFalse(BmSyncHelper.awaitDerived(1000, () -> false));
        var error = new IllegalStateException("no context");
        assertSame(error, assertThrows(IllegalStateException.class,
                () -> BmSyncHelper.awaitDerived(1000, () -> { throw error; })));
    }

    @Test(timeout = 5000) public void cancellationInterruptsTheNativeWaitAndDoesNotReturnTrue() throws Exception {
        var started = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        var cancelled = new AtomicBoolean();
        Thread caller = new Thread(() -> {
            try {
                BmSyncHelper.awaitDerived(30000, () -> {
                    started.countDown();
                    try {
                        new CountDownLatch(1).await();
                        return true;
                    } finally {
                        stopped.countDown();
                    }
                });
            } catch (InterruptedException expected) {
                cancelled.set(true);
            }
        });
        caller.setDaemon(true);
        caller.start();
        try {
            assertTrue(started.await(2, TimeUnit.SECONDS));
        } finally {
            caller.interrupt();
        }
        caller.join(1000);
        assertTrue(cancelled.get());
        assertTrue(stopped.await(1, TimeUnit.SECONDS));
    }
}
