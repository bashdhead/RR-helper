package com.rr.helper;

import android.content.Context;
import android.util.Base64;
import com.topjohnwu.superuser.Shell;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

final class PartitionRepository {
    static final class Info {
        static final class Detected {
            final String family, label, root, catalog;
            final boolean managed;
            Detected(Map<String,String> values,int index) {
                family=values.get("distro"+index); label=values.get("description"+index);
                root=values.get("root"+index); catalog=values.get("catalog"+index);
                managed="1".equals(values.get("managed"+index));
            }
        }
        final PartitionTarget target;
        final String content, description, root;
        final int distroCount;
        final String distro;
        final boolean canAdd;
        final java.util.List<Detected> installations=new java.util.ArrayList<>();
        Info(Map<String,String> values) {
            target=new PartitionTarget(values.get("request"),values.get("device"),values.get("deviceId"),
                    values.get("label"),values.get("filesystem"),values.get("uuid"),
                    Long.parseLong(values.getOrDefault("imageOffset","0")),Long.parseLong(values.getOrDefault("imageBytes","0")));
            content=values.get("content");
            canAdd="1".equals(values.get("canAdd"));
            distro=values.get("distro1"); root=values.get("root1");
            distroCount=Integer.parseInt(values.getOrDefault("count","0"));
            StringBuilder text=new StringBuilder();
            for (int i=1;i<=distroCount;i++) {
                installations.add(new Detected(values,i));
                if (i>1) text.append("\n");
                text.append(values.get("description"+i)).append("\n").append(values.get("root"+i));
            }
            description=distroCount>0 ? text.toString() : values.getOrDefault("description","Empty Linux filesystem");
        }
        boolean empty() { return "empty".equals(content) && target.linuxFilesystem(); }
        String summary() {
            return target.request+"\n"+target.device+" · "+target.label+" · "+target.filesystem+"\n"+description;
        }
    }

    static Info inspect(Context context,String requested) throws IOException {
        try {
            utils.copyAssets(context);
            String script=new File(context.getFilesDir(),"distro-partition-inspect.sh").getAbsolutePath();
            try (Shell shell=Shell.Builder.create().setContext(context).build()) {
                if (!shell.isRoot()) throw new IOException("Grant RR helper root access to inspect partitions.");
                Shell.Result result=shell.newJob().add("/system/bin/sh "+quote(script)+" "+quote(requested))
                        .to(new ArrayList<>(),new ArrayList<>()).exec();
                if (!result.isSuccess()) {
                    String error=android.text.TextUtils.join("\n",result.getErr());
                    throw new IOException(error.isEmpty()?"Partition inspection failed. Nothing was changed.":error);
                }
                Map<String,String> fields=new LinkedHashMap<>();
                for (String line : result.getOut()) {
                    String[] pieces=line.split("\t",2);
                    if (pieces.length==2) fields.put(pieces[0],new String(Base64.decode(pieces[1],Base64.DEFAULT),StandardCharsets.UTF_8));
                }
                return new Info(fields);
            }
        } catch (IOException error) { throw error; }
        catch (Exception error) { throw new IOException(error.getMessage()==null?"Partition inspection failed.":error.getMessage(),error); }
    }
    static String quote(String value) { return "'"+value.replace("'","'\\''")+"'"; }
}
