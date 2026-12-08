package com.rr.helper;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import androidx.preference.PreferenceManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class DistroInventory {
    private static final String CACHE="rr-installed-systems-cache-v1";
    static final class Entry {
        final DistroCatalog.Variant variant;
        final boolean windows, available, mounted, running;
        final String label, root, request, filesystem, detail;
        final String sharedFolder, sharedHomes;
        final boolean exported;
        Entry(DistroCatalog.Variant variant,boolean available,boolean mounted,boolean running) {
            this(variant,available,mounted,running,false,DistroExports.folder(variant));
        }
        Entry(DistroCatalog.Variant variant,boolean available,boolean mounted,boolean running,boolean exported,String sharedFolder) {
            this(variant,available,mounted,running,exported,sharedFolder,variant.partition==null?"":variant.partition.filesystem,"");
        }
        Entry(DistroCatalog.Variant variant,boolean available,boolean mounted,boolean running,boolean exported,String sharedFolder,String filesystem,String detail) {
            this(variant,available,mounted,running,exported,sharedFolder,filesystem,detail,"");
        }
        Entry(DistroCatalog.Variant variant,boolean available,boolean mounted,boolean running,boolean exported,String sharedFolder,String filesystem,String detail,String sharedHomes) {
            this.variant=variant; windows=false; this.available=available; this.mounted=mounted; this.running=running;
            label=variant.label; root=variant.target(); request=variant.partition==null?"":variant.partition.request;
            this.exported=exported;this.sharedFolder=sharedFolder;
            this.filesystem=filesystem;this.detail=detail;
            this.sharedHomes=sharedHomes;
        }
        Entry(Map<String,String> values) {
            variant=null; windows=!"storage".equals(values.get("type")); available=windows; running=false;
            mounted="1".equals(values.get("mounted")); label=values.getOrDefault("label",windows?"Windows":"Linux partition");
            root=values.getOrDefault("root","/mnt/Windows"); request=values.getOrDefault("request","");
            exported=false;sharedFolder="";sharedHomes="";
            filesystem=values.getOrDefault("filesystem","");detail=values.getOrDefault("detail","");
        }
        JSONObject json() throws org.json.JSONException {
            JSONObject value=new JSONObject().put("windows",windows).put("available",available).put("mounted",mounted).put("running",running)
                    .put("exported",exported).put("sharedFolder",sharedFolder).put("label",label).put("root",root).put("request",request)
                    .put("filesystem",filesystem).put("detail",detail).put("sharedHomes",sharedHomes);
            if (variant!=null) value.put("variant",DistroInstallations.json(variant));
            return value;
        }
        static Entry from(JSONObject value) throws org.json.JSONException {
            if (!value.has("variant")) {
                Map<String,String> fields=new LinkedHashMap<>();fields.put("root",value.getString("root"));fields.put("request",value.getString("request"));
                fields.put("type",value.optBoolean("windows")?"windows":"storage");fields.put("label",value.optString("label"));
                fields.put("filesystem",value.optString("filesystem"));fields.put("detail",value.optString("detail"));
                fields.put("mounted",value.optBoolean("mounted")?"1":"0");return new Entry(fields);
            }
            DistroCatalog.Variant variant=DistroInstallations.from(value.getJSONObject("variant"));
            return new Entry(variant,value.optBoolean("available"),value.optBoolean("mounted"),value.optBoolean("running"),value.optBoolean("exported"),
                    value.optString("sharedFolder",DistroExports.folder(variant)),value.optString("filesystem",variant.partition==null?"":variant.partition.filesystem),value.optString("detail",""),value.optString("sharedHomes",""));
        }
    }

    static String signature(Context context) { return PreferenceManager.getDefaultSharedPreferences(context).getString(CACHE,null); }
    static List<Entry> cached(Context context) {
        String value=signature(context);if(value==null)return null;
        try {
            JSONArray array=new JSONArray(value);List<Entry> entries=new ArrayList<>();
            for(int i=0;i<array.length();i++)entries.add(Entry.from(array.getJSONObject(i)));
            return entries;
        } catch(Exception ignored) { return null; }
    }
    static synchronized void cache(Context context,List<Entry> entries) {
        try {
            JSONArray array=new JSONArray();for(Entry entry:entries)array.put(entry.json());
            PreferenceManager.getDefaultSharedPreferences(context).edit().putString(CACHE,array.toString()).apply();
        } catch(org.json.JSONException error) { throw new IllegalArgumentException("Could not remember installed systems.",error); }
    }
    static synchronized void rememberInstalled(Context context,DistroCatalog.Variant variant) {
        List<Entry> entries=cached(context);if(entries==null)return;
        entries.removeIf(entry -> entry.variant!=null && entry.variant.id.equals(variant.id));
        entries.add(new Entry(variant,true,false,false));sort(entries);cache(context,entries);
    }
    static synchronized void forget(Context context,String id) {
        List<Entry> entries=cached(context);if(entries==null)return;
        entries.removeIf(entry -> entry.variant!=null && entry.variant.id.equals(id));cache(context,entries);
    }
    static synchronized void updateWindows(Context context,boolean mounted) {
        List<Entry> entries=cached(context);if(entries==null)return;
        for(int i=0;i<entries.size();i++) {
            Entry entry=entries.get(i);if(!entry.windows)continue;
            Map<String,String> values=new LinkedHashMap<>();values.put("root",entry.root);values.put("request",entry.request);
            values.put("filesystem",entry.filesystem);
            values.put("mounted",mounted?"1":"0");entries.set(i,new Entry(values));
        }
        cache(context,entries);
    }
    static synchronized void update(Context context,String id,Boolean running,Boolean mounted,Boolean exported,String folder) {
        List<Entry> entries=cached(context);if(entries==null)return;
        for(int i=0;i<entries.size();i++) {
            Entry entry=entries.get(i);
            if(entry.variant!=null && entry.variant.id.equals(id))entries.set(i,new Entry(entry.variant,entry.available,
                    mounted==null?entry.mounted:mounted,running==null?entry.running:running,exported==null?entry.exported:exported,
                    folder==null?entry.sharedFolder:folder,entry.filesystem,entry.detail,entry.sharedHomes));
        }
        cache(context,entries);
    }
    static synchronized void updateExport(Context context,String id,boolean exported,String folder,String homes) {
        List<Entry> entries=cached(context);if(entries==null)return;
        for(int i=0;i<entries.size();i++) {
            Entry entry=entries.get(i);
            if(entry.variant!=null && entry.variant.id.equals(id))entries.set(i,new Entry(entry.variant,entry.available,
                    exported || entry.mounted,entry.running,exported,folder==null?entry.sharedFolder:folder,
                    entry.filesystem,entry.detail,homes==null?entry.sharedHomes:homes));
        }
        cache(context,entries);
    }
    private static void sort(List<Entry> entries) { entries.sort((a,b) -> a.windows!=b.windows ? (a.windows?1:-1) : a.label.compareToIgnoreCase(b.label)); }

    static List<Entry> read(Context context) throws IOException {
        Map<String,Map<String,String>> records=new LinkedHashMap<>();
        Set<String> registered=new HashSet<>();
        Map<String,Map<String,String>> exports=new LinkedHashMap<>();
        for (String line : DistroActions.run(context,"distro-inventory.sh")) {
            String[] fields=line.split("\t",2);
            if (fields.length==2 && fields[0].startsWith("registry.")) { registered.add(fields[0].substring("registry.".length())); continue; }
            if(fields.length==2 && fields[0].startsWith("export.")) {
                int point=fields[0].lastIndexOf('.');String id=fields[0].substring("export.".length(),point),key=fields[0].substring(point+1);
                exports.computeIfAbsent(id,ignored -> new LinkedHashMap<>()).put(key,new String(Base64.decode(fields[1],Base64.DEFAULT),StandardCharsets.UTF_8));continue;
            }
            if (fields.length!=2 || !fields[0].startsWith("system") || !fields[0].contains(".")) continue;
            int separator=fields[0].indexOf('.');
            String prefix=fields[0].substring(0,separator),key=fields[0].substring(separator+1);
            try { records.computeIfAbsent(prefix,ignored -> new LinkedHashMap<>()).put(key,
                    new String(Base64.decode(fields[1],Base64.DEFAULT),StandardCharsets.UTF_8)); }
            catch (IllegalArgumentException error) { throw new IOException("Invalid installed-system information.",error); }
        }
        List<Entry> entries=new ArrayList<>(); Set<String> seen=new HashSet<>();
        SharedPreferences preferences=PreferenceManager.getDefaultSharedPreferences(context);
        for (Map<String,String> values : records.values()) {
            if ("windows".equals(values.get("type")) || "storage".equals(values.get("type"))) { entries.add(new Entry(values)); continue; }
            if (!"linux".equals(values.get("type"))) continue;
            try {
                String id=values.get("id");
                DistroCatalog.Variant base=DistroCatalog.detected(values.get("catalog"),values.get("family"));
                PartitionTarget partition=null;
                if (values.containsKey("uuid")) partition=new PartitionTarget(values.get("request"),values.get("device"),values.get("deviceId"),
                        values.get("partitionLabel"),values.get("filesystem"),values.get("uuid"),Long.parseLong(values.getOrDefault("imageOffset","0")),Long.parseLong(values.getOrDefault("imageBytes","0")));
                String label=values.getOrDefault("label",base.label);
                if (!DistroInstallations.validName(label)) label=base.label;
                int number=Integer.parseInt(values.getOrDefault("number","1"));
                boolean existing="1".equals(values.get("existing"));
                DistroCatalog.Variant variant=existing?DistroCatalog.Variant.existing(base,id,label,values.get("root"),partition,number)
                        :new DistroCatalog.Variant(base,id,label,partition,number);
                if (!existing && DistroCatalog.KALI_DEFAULT_ROOT.equals(values.get("root")))
                    variant=variant.withLocalRoot(DistroCatalog.KALI_DEFAULT_ROOT);
                if (!variant.target().equals(values.get("root"))) continue;
                try {
                    if (existing && !preferences.contains("rr-distro-location-"+id)) throw new IllegalArgumentException();
                    DistroCatalog.Variant saved=DistroInstallations.find(context,id);
                    if (saved.target().equals(variant.target()) && saved.catalogId.equals(variant.catalogId)) {
                        variant=existing?DistroCatalog.Variant.existing(base,id,saved.label,variant.target(),partition,Math.max(number,saved.number))
                                :new DistroCatalog.Variant(base,id,saved.label,partition,Math.max(number,saved.number)).withLocalRoot(variant.localRoot);
                    }
                } catch (IllegalArgumentException ignored) {}
                DistroInstallations.save(context,variant);
                preferences.edit().putBoolean(DistroInstallWorker.installedKey(id),true).apply();
                seen.add(id);
                Map<String,String> exported=exports.getOrDefault(id,java.util.Collections.emptyMap());
                entries.add(new Entry(variant,true,"1".equals(values.get("mounted")),"1".equals(values.get("running")),
                        "1".equals(exported.get("mounted")),exported.getOrDefault("folder",DistroExports.folder(variant)),values.getOrDefault("filesystem",""),values.getOrDefault("detail",""),exported.getOrDefault("homes","")));
            } catch (IllegalArgumentException error) { throw new IOException("Could not read an installed Linux identity.",error); }
        }
        for (String key : preferences.getAll().keySet()) {
            if (!key.startsWith("rr-distro-location-")) continue;
            String id=key.substring("rr-distro-location-".length());
            if (seen.contains(id)) continue;
            if (preferences.getBoolean(DistroInstallWorker.pendingKey(id),false)) continue;
            try {
                DistroCatalog.Variant saved=DistroInstallations.find(context,id);
                if (saved.partition!=null && registered.contains(id) && preferences.getBoolean(DistroInstallWorker.installedKey(id),false)) entries.add(new Entry(saved,false,false,false));
                else preferences.edit().putBoolean(DistroInstallWorker.installedKey(id),false).apply();
            } catch (IllegalArgumentException ignored) {}
        }
        sort(entries);cache(context,entries);
        DistroShortcuts.refreshArtwork(context,entries);
        return entries;
    }

    static String existingId(String root) {
        if ("/data/local/lix".equals(root)) return "legacy-lix";
        try {
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(root.getBytes(StandardCharsets.UTF_8));
            StringBuilder id=new StringBuilder("existing-");
            for (int i=0;i<6;i++) id.append(String.format(java.util.Locale.ROOT,"%02x",hash[i]&255));
            return id.toString();
        } catch (Exception error) { throw new IllegalArgumentException("Could not identify the existing Linux folder.",error); }
    }

    static void keep(Context context,PartitionRepository.Info info) throws IOException {
        for (PartitionRepository.Info.Detected found : info.installations) {
            if (found.managed) continue;
            DistroCatalog.Variant base;
            try { base=DistroCatalog.detected(found.catalog,found.family); } catch (IllegalArgumentException error) { base=DistroCatalog.find("existing-linux"); }
            DistroCatalog.Variant variant=DistroCatalog.Variant.existing(base,existingId(found.root),found.label,found.root,info.target);
            DistroActions.prepareExisting(context,variant);
            DistroInstallations.save(context,variant);
            PreferenceManager.getDefaultSharedPreferences(context).edit().putBoolean(DistroInstallWorker.installedKey(variant.id),true).apply();
        }
        read(context);
    }
}
