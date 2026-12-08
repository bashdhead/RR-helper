package com.rr.helper;

import android.os.Build;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.OneTimeWorkRequest;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

/** Exercise WorkManager's real API-23+ validation, which JVM Android stubs skip. */
public class DistroStageCleanupWorkerTest {
    private static Object memory;
    private static Method readInt,writeInt;
    private static Object sdkBase;
    private static long sdkOffset;
    private static int originalSdk;

    @BeforeClass public static void useAndroid11Validation() throws Exception {
        Class<?> unsafe=Class.forName("sun.misc.Unsafe");
        Field singleton=unsafe.getDeclaredField("theUnsafe");singleton.setAccessible(true);
        memory=singleton.get(null);
        Field sdk=Build.VERSION.class.getDeclaredField("SDK_INT");
        sdkBase=unsafe.getMethod("staticFieldBase",Field.class).invoke(memory,sdk);
        sdkOffset=(Long)unsafe.getMethod("staticFieldOffset",Field.class).invoke(memory,sdk);
        readInt=unsafe.getMethod("getIntVolatile",Object.class,long.class);
        writeInt=unsafe.getMethod("putIntVolatile",Object.class,long.class,int.class);
        originalSdk=(Integer)readInt.invoke(memory,sdkBase,sdkOffset);
        writeInt.invoke(memory,sdkBase,sdkOffset,30);
        assertEquals(30,((Integer)readInt.invoke(memory,sdkBase,sdkOffset)).intValue());
    }

    @AfterClass public static void restoreAndroidStub() throws Exception {
        if(writeInt!=null)writeInt.invoke(memory,sdkBase,sdkOffset,originalSdk);
    }

    @Test public void originalIdleAndBackoffCombinationReproducesReportedCrash() {
        IllegalArgumentException error=assertThrows(IllegalArgumentException.class,() ->
                new OneTimeWorkRequest.Builder(DistroStageCleanupWorker.class)
                        .setConstraints(new Constraints.Builder().setRequiresDeviceIdle(true).build())
                        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS).build());
        assertEquals("Cannot set backoff criteria on an idle mode job",error.getMessage());
    }

    @Test public void cleanupRequestBuildsWithItsIdleAndBatteryConstraints() {
        OneTimeWorkRequest request=DistroStageCleanupWorker.createRequest(Data.EMPTY);
        assertTrue(request.getWorkSpec().constraints.requiresDeviceIdle());
        assertTrue(request.getWorkSpec().constraints.requiresBatteryNotLow());
        assertTrue(request.getTags().contains("rr-linux-cancel-cleanup"));
    }

    @Test public void cleanupRequestPreservesItsExactStageIdentity() {
        Data input=new Data.Builder().putString("cleanupId","alpine-1234abcd")
                .putString("cleanupOperation","1234567890abcdef1234567890abcdef")
                .putString("cleanupRequest","/dev/block/sda33")
                .putString("cleanupUuid","01494fe7-d3a5-4761-ad75-07b2b511d801")
                .putString("cleanupMountBase","/data/local/lix/rr-partitions/6aeb94be9054").build();
        OneTimeWorkRequest request=DistroStageCleanupWorker.createRequest(input);
        assertEquals(input,request.getWorkSpec().input);
    }
}
