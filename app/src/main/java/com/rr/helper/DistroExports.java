package com.rr.helper;

import android.content.Context;
import android.util.Base64;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

final class DistroExports {
    static String folder(DistroCatalog.Variant variant) {
        if(variant.id.equals(variant.catalogId))return variant.id;
        String name=variant.label.trim().replaceAll("[^A-Za-z0-9._-]+","_").replaceAll("^[_ .-]+|[_ .-]+$","");
        if(name.isEmpty())name=variant.id;
        if(name.length()>48)name=name.substring(0,48);
        return name;
    }
    static Map<String,String> mount(Context context,DistroCatalog.Variant variant,boolean unmount) throws IOException {
        DistroActions.prepareExisting(context,variant);
        Map<String,String> values=new LinkedHashMap<>();
        for(String line:DistroActions.run(context,"distro-export.sh",unmount?"unmount":"mount",variant.id,folder(variant),
                String.valueOf(android.os.Process.myUid()/100000))) {
            String[] fields=line.split("\t",2);
            if(fields.length==2)values.put(fields[0],new String(Base64.decode(fields[1],Base64.DEFAULT),StandardCharsets.UTF_8));
        }
        DistroInventory.updateExport(context,variant.id,!unmount,values.get("folder"),values.get("homes"));
        return values;
    }
}
