package com.rr.helper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public class DistroOperationsTest {
    @Test public void duplicateTapAndNewCardShareTheSameBusyState() {
        String id="operation-test-refresh";
        try {
            assertTrue(DistroOperations.begin(id,17));
            assertFalse(DistroOperations.begin(id,18));
            assertEquals(Integer.valueOf(17),DistroOperations.message(id));
            DistroOperations.finish(id);
            assertNull(DistroOperations.message(id));
            assertTrue(DistroOperations.begin(id,18));
        } finally {DistroOperations.finish(id);}
    }
    @Test public void anotherDistroRemainsIndependent() {
        try {
            assertTrue(DistroOperations.begin("operation-test-a",1));
            assertTrue(DistroOperations.begin("operation-test-b",2));
            DistroOperations.finish("operation-test-a");
            assertEquals(Integer.valueOf(2),DistroOperations.message("operation-test-b"));
        } finally {DistroOperations.finish("operation-test-a");DistroOperations.finish("operation-test-b");}
    }
    @Test public void concurrentRequestsHaveExactlyOneWinner() throws Exception {
        String id="operation-test-concurrent";CountDownLatch start=new CountDownLatch(1);
        AtomicInteger winners=new AtomicInteger();List<Thread> threads=new ArrayList<>();
        try {
            for(int i=0;i<16;i++) {
                Thread thread=new Thread(() -> {
                    try {start.await();if(DistroOperations.begin(id,1))winners.incrementAndGet();}
                    catch(InterruptedException error) {Thread.currentThread().interrupt();}
                });threads.add(thread);thread.start();
            }
            start.countDown();for(Thread thread:threads)thread.join();
            assertEquals(1,winners.get());
        } finally {DistroOperations.finish(id);}
    }
}
