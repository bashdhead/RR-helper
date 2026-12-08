package com.rr.helper;

import org.json.JSONException;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

final class PartitionTarget {
    final String request, device, deviceId, label, filesystem, uuid, key, mountBase;
    final long imageOffset, imageBytes;

    PartitionTarget(String request, String device, String deviceId, String label, String filesystem, String uuid) {
        this(request,device,deviceId,label,filesystem,uuid,0,0);
    }

    PartitionTarget(String request, String device, String deviceId, String label, String filesystem, String uuid,long imageOffset,long imageBytes) {
        if (request == null || !(request.matches("/dev/block/sda[1-9][0-9]*")
                || request.matches("/dev/block/by-name/[A-Za-z0-9][A-Za-z0-9._-]{0,63}")))
            throw new IllegalArgumentException("Invalid partition path.");
        if (request.startsWith("/dev/block/by-name/")) PartitionPolicy.namedPath(request.substring(request.lastIndexOf('/')+1));
        if (device == null || !device.matches("/dev/block/[A-Za-z0-9_-]+")
                || deviceId == null || !deviceId.matches("[0-9]+:[0-9]+")
                || uuid == null || !uuid.matches("[A-Za-z0-9-]+")
                || (PartitionPolicy.protectedName(label) && !("cust".equals(label) && imageOffset>0 && imageBytes>0)))
            throw new IllegalArgumentException("Invalid or protected partition identity.");
        if (imageOffset<0 || imageBytes<0 || (imageOffset==0)!=(imageBytes==0) || imageOffset%512!=0 || imageBytes%512!=0
                || imageOffset>Long.MAX_VALUE-imageBytes)
            throw new IllegalArgumentException("Invalid inner filesystem range.");
        this.request=request; this.device=device; this.deviceId=deviceId; this.label=label;
        this.filesystem=filesystem; this.uuid=uuid;
        this.imageOffset=imageOffset;this.imageBytes=imageBytes;
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(uuid.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex=new StringBuilder();
            for (byte b : digest) hex.append(String.format(Locale.ROOT,"%02x",b & 255));
            key=hex.substring(0,12);
        } catch (Exception error) { throw new IllegalArgumentException(error); }
        mountBase="/data/local/lix/rr-partitions/"+key;
    }

    boolean linuxFilesystem() { return filesystem != null && filesystem.matches("ext[234]"); }
    String installId(String catalogId) { return "part-"+key+"-"+catalogId; }
    String root(String id) { return mountBase+"/"+id; }
    String launcher(String id) { return "/data/local/.rr-helper-partitions/"+id+"/launch.sh"; }

    JSONObject json() throws JSONException {
        return new JSONObject().put("request",request).put("device",device).put("deviceId",deviceId)
                .put("label",label).put("filesystem",filesystem).put("uuid",uuid).put("imageOffset",imageOffset).put("imageBytes",imageBytes);
    }
    static PartitionTarget from(JSONObject value) throws JSONException {
        return new PartitionTarget(value.getString("request"),value.getString("device"),value.getString("deviceId"),
                value.getString("label"),value.getString("filesystem"),value.getString("uuid"),value.optLong("imageOffset",0),value.optLong("imageBytes",0));
    }
}
