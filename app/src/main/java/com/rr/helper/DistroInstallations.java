package com.rr.helper;

import android.content.Context;
import androidx.preference.PreferenceManager;
import org.json.JSONObject;
import java.util.UUID;
import java.util.Map;

final class DistroInstallations {
    private static String key(String id) { return "rr-distro-location-"+id; }
    static void save(Context context,DistroCatalog.Variant variant) {
        try {
            String value=json(variant).toString();
            PreferenceManager.getDefaultSharedPreferences(context).edit().putString(key(variant.id),value).apply();
        } catch (Exception error) { throw new IllegalArgumentException("Could not save the installation target.",error); }
    }
    static JSONObject json(DistroCatalog.Variant variant) throws org.json.JSONException {
        JSONObject result=new JSONObject().put("catalogId",variant.catalogId).put("family",variant.family).put("id",variant.id).put("label",variant.label)
                .put("legacy",variant.legacy).put("number",variant.number);
        if (variant.partition!=null) result.put("partition",variant.partition.json());
        if (variant.legacy) result.put("existingRoot",variant.existingRoot);
        if (variant.localRoot!=null) result.put("localRoot",variant.localRoot);
        return result;
    }
    static DistroCatalog.Variant from(JSONObject json) throws org.json.JSONException {
        DistroCatalog.Variant base=DistroCatalog.detected(json.getString("catalogId"),json.optString("family",null));
        PartitionTarget partition=json.has("partition")?PartitionTarget.from(json.getJSONObject("partition")):null;
        if (json.optBoolean("legacy")) return DistroCatalog.Variant.existing(base,json.getString("id"),json.optString("label",base.label),
                json.getString("existingRoot"),partition,json.optInt("number",1));
        return new DistroCatalog.Variant(base,json.getString("id"),json.optString("label",base.label),partition,json.optInt("number",1))
                .withLocalRoot(json.optString("localRoot",null));
    }
    static DistroCatalog.Variant find(Context context,String id) {
        try {
            String value=PreferenceManager.getDefaultSharedPreferences(context).getString(key(id),null);
            if (value==null) {
                if ("legacy-lix".equals(id)) return DistroCatalog.Variant.legacy(DistroCatalog.find("ubuntu-resolute"),"Existing Linux · lix");
                return DistroCatalog.find(id);
            }
            JSONObject json=new JSONObject(value);
            DistroCatalog.Variant base=DistroCatalog.detected(json.getString("catalogId"),json.optString("family",null));
            DistroCatalog.Variant result;
            if (json.optBoolean("legacy")) result=DistroCatalog.Variant.existing(base,id,json.optString("label",base.label),
                    json.optString("existingRoot","/data/local/lix"),json.has("partition") ? PartitionTarget.from(json.getJSONObject("partition")) : null,json.optInt("number",1));
            else if (!json.has("id")) result=new DistroCatalog.Variant(base,PartitionTarget.from(json.getJSONObject("partition")));
            else result=new DistroCatalog.Variant(base,json.getString("id"),json.optString("label",base.label),
                    json.has("partition") ? PartitionTarget.from(json.getJSONObject("partition")) : null,json.optInt("number",1))
                    .withLocalRoot(json.optString("localRoot",null));
            if (!result.id.equals(id)) throw new IllegalArgumentException("Invalid Linux installation identity.");
            return result;
        } catch (Exception error) { throw new IllegalArgumentException("Unknown Linux installation.",error); }
    }

    static DistroCatalog.Variant fresh(Context context,DistroCatalog.Variant base,PartitionTarget partition) throws java.io.IOException {
        int count=0, number=1;
        java.util.Set<Integer> numbers=new java.util.HashSet<>();
        Map<String,?> values=PreferenceManager.getDefaultSharedPreferences(context).getAll();
        java.util.Set<String> ids=new java.util.HashSet<>();
        for (String name : values.keySet()) {
            if (name.startsWith("rr-distro-location-")) {
                String id=name.substring("rr-distro-location-".length());
                if (active(values,id)) ids.add(id);
            }
            if (name.startsWith("rr-distro-installed-") && Boolean.TRUE.equals(values.get(name))) ids.add(name.substring("rr-distro-installed-".length()));
        }
        for (String id : ids) {
            try {
                DistroCatalog.Variant saved=find(context,id);
                if (saved.catalogId.equals(base.catalogId)) count++;
                if (saved.family.equals(base.family)) numbers.add(saved.number);
            } catch (IllegalArgumentException ignored) {}
        }
        String suffix=UUID.randomUUID().toString().replace("-","").substring(0,8);
        while (numbers.contains(number)) number++;
        String id=(partition==null ? base.catalogId : partition.installId(base.catalogId))+"-"+suffix;
        String label=base.label+" #"+(count+1);
        while (nameUsed(context,label,id)) { count++; label=base.label+" #"+(count+1); }
        DistroCatalog.Variant result=new DistroCatalog.Variant(base,id,label,partition,number);
        if (partition==null && "kali".equals(base.family) && !kaliSlotReserved(values,id)
                && DistroActions.run(context,"distro-kali-slot.sh").contains("available"))
            result=result.withLocalRoot(DistroCatalog.KALI_DEFAULT_ROOT);
        return result;
    }

    /** Pending downloads reserve the primary slot; deleted/cancelled installs do not. */
    static boolean kaliSlotReserved(Map<String,?> values,String exceptId) {
        for (String name : values.keySet()) {
            if (!name.startsWith("rr-distro-location-")) continue;
            String id=name.substring("rr-distro-location-".length());
            if (id.equals(exceptId) || !active(values,id)) continue;
            try {
                Object stored=values.get(name);
                if (stored instanceof String && DistroCatalog.KALI_DEFAULT_ROOT.equals(from(new JSONObject((String)stored)).target())) return true;
            } catch (Exception ignored) { /* Malformed records cannot select arbitrary paths. */ }
        }
        return false;
    }

    static boolean nameUsed(Context context,String label,String exceptId) {
        Map<String,?> values=PreferenceManager.getDefaultSharedPreferences(context).getAll();
        java.util.Set<String> ids=new java.util.HashSet<>();
        for (String key : values.keySet()) {
            if (key.startsWith("rr-distro-location-")) {
                String id=key.substring("rr-distro-location-".length());
                if (active(values,id)) ids.add(id);
            }
            if (key.startsWith("rr-distro-installed-") && Boolean.TRUE.equals(values.get(key))) ids.add(key.substring("rr-distro-installed-".length()));
        }
        for (String id : ids) {
            if (id.equals(exceptId)) continue;
            try { if (find(context,id).label.equalsIgnoreCase(label)) return true; } catch (IllegalArgumentException ignored) {}
        }
        return false;
    }

    static boolean validName(String label) {
        if (label==null || label.trim().isEmpty() || label.length()>64) return false;
        for (int i=0;i<label.length();i++) if (Character.isISOControl(label.charAt(i))) return false;
        return true;
    }

    private static boolean active(Map<String,?> values,String id) {
        return Boolean.TRUE.equals(values.get(DistroInstallWorker.installedKey(id))) || Boolean.TRUE.equals(values.get(DistroInstallWorker.pendingKey(id)));
    }
}
