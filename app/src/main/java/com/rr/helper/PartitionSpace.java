package com.rr.helper;

import android.content.Context;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class PartitionSpace {
    static final class Info {
        final String name,role,device,node,filesystem,error;
        final long size,total,used,free;
        final boolean available;
        Info(Map<String,String> values) {
            name=values.getOrDefault("name","");role=values.getOrDefault("role","");device=values.getOrDefault("device","");
            node=values.getOrDefault("node","");filesystem=values.getOrDefault("filesystem","unknown");error=values.getOrDefault("error","");
            size=number(values,"size");total=number(values,"total");used=number(values,"used");free=number(values,"free");available="1".equals(values.get("available"));
        }
        private static long number(Map<String,String> values,String field) {
            long value=Long.parseLong(values.getOrDefault(field,"0"));
            if(value<0)throw new IllegalArgumentException("Invalid partition size.");return value;
        }
    }
    static List<Info> read(Context context) throws IOException {
        try {
            Map<String,Map<String,String>> records=new LinkedHashMap<>();
            for(String line:DistroActions.run(context,"partition-space.sh")) {
                String[] fields=line.split("\t",2);
                if(fields.length!=2 || !fields[0].startsWith("partition") || !fields[0].contains("."))continue;
                int point=fields[0].indexOf('.');String prefix=fields[0].substring(0,point),key=fields[0].substring(point+1);
                records.computeIfAbsent(prefix,ignored -> new LinkedHashMap<>()).put(key,new String(Base64.decode(fields[1],Base64.DEFAULT),StandardCharsets.UTF_8));
            }
            List<Info> results=new ArrayList<>();for(Map<String,String> record:records.values())results.add(new Info(record));
            results.sort((a,b) -> a.role.equals("userdata")!=b.role.equals("userdata")?(a.role.equals("userdata")?-1:1):a.node.compareTo(b.node));
            return results;
        } catch(IOException error) { throw error; }
        catch(Exception error) { throw new IOException("Could not read partition sizes and free space.",error); }
    }
}
