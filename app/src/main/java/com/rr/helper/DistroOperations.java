package com.rr.helper;

import java.util.concurrent.ConcurrentHashMap;

/** Survives card refreshes and Activity recreation while a root action runs. */
final class DistroOperations {
    private static final ConcurrentHashMap<String,Integer> active = new ConcurrentHashMap<>();
    static boolean begin(String id,int message) { return active.putIfAbsent(id,message)==null; }
    static Integer message(String id) { return active.get(id); }
    static void finish(String id) { active.remove(id); }
    private DistroOperations() {}
}
