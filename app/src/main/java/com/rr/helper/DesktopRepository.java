package com.rr.helper;

import android.content.Context;
import androidx.preference.PreferenceManager;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class DesktopRepository {
    private static void prepare(Context context,DistroCatalog.Variant variant) throws IOException {
        if(variant.legacy)DistroActions.prepareExisting(context,variant);
        else DistroActions.run(context,variant.partition==null?"distro-refresh.sh":"distro-volume-refresh.sh",variant.id);
    }
    static DesktopPlan plan(Context context,DistroCatalog.Variant variant,String desktop) throws IOException {
        DesktopCatalog.find(desktop);prepare(context,variant);
        DesktopPlan base=DesktopPlan.parse(DistroActions.run(context,"distro-desktop.sh","plan",variant.id,desktop));
        final DesktopPlan expanded;
        try {
            // The supervisor's positional layout is display, width, height,
            // expected hash, secret, then the audio flag. Keep the first five
            // optional values empty so the final 1 reaches with_audio.
            expanded=DesktopPlan.parse(DistroActions.run(context,"distro-desktop.sh","plan",variant.id,desktop,"","","","","","1"));
        } catch (IOException unavailable) {
            throw new IOException("Desktop audio packages could not be resolved. Refresh this distro and retry; audio is required for desktop installation.", unavailable);
        }
        if (!base.manager.equals(expanded.manager))
            throw new IOException("The package manager changed while resolving desktop audio. Refresh this distro and retry.");
        DesktopPlan selected=DesktopPlan.selectAudio(base,expanded);
        if (!selected.audio || !selected.packages.matches(".*\\bpulseaudio(?:-utils)?\\b.*"))
            throw new IOException("The package manager did not include the required desktop audio packages.");
        return selected;
    }
    static DesktopDiscovery discover(Context context, DistroCatalog.Variant variant) throws IOException {
        prepare(context, variant);
        return DesktopDiscovery.parse(DistroActions.run(context, "distro-desktop.sh", "discover", variant.id));
    }
    static void repairVnc(Context context, DistroCatalog.Variant variant, String desktop) throws IOException {
        DesktopCatalog.find(desktop);
        List<String> lines = DistroActions.run(context, "distro-desktop.sh", "repair-vnc", variant.id, desktop);
        boolean ready = false;
        for (String line : lines) if (line.equals("RR_DESKTOP_VNC_READY=1") || line.equals("RR_DESKTOP_VNC_REPAIRED=" + desktop)) ready = true;
        if (!ready) throw new IOException("The distro did not confirm that its VNC components are ready.");
    }
    static void selectDesktop(Context context,DistroCatalog.Variant variant,String desktop) throws IOException {
        DesktopCatalog.find(desktop);
        prepare(context,variant);
        DesktopWallpapers.prepare(context,variant,null);
        List<String> lines=DistroActions.run(context,"distro-desktop.sh","select",variant.id,desktop);
        if(!lines.contains("RR_DESKTOP_SELECTED="+desktop))throw new IOException("The distro did not save the selected desktop session.");
    }
    static boolean install(Context context,DistroCatalog.Variant variant,String desktop,String hash,boolean audio,File cancel) throws IOException {
        DesktopCatalog.find(desktop);
        if (!audio) throw new IOException("Desktop audio is required and was not included in the confirmed package plan.");
        // The preview already refreshed repositories. Refreshing again here can change
        // the package hash while a mirror publishes metadata.
        try { DesktopWallpapers.prepare(context,variant,cancel); }
        catch(InterruptedIOException stopped) { if(cancel.length()>0)return false;throw stopped; }
        List<String> lines=DistroActions.run(context,"distro-desktop.sh","install",variant.id,desktop,"","","",hash,"",audio?"1":"0",cancel.getAbsolutePath());
        if(lines.contains("RR_DESKTOP_CANCELLED=1"))return false;
        if(!lines.contains("RR_DESKTOP_INSTALLED="+desktop))throw new IOException("The desktop did not finish installing.");
        return true;
    }
    static synchronized int display(Context context,String id) throws IOException {
        String prefix="rr-desktop-display-",key=prefix+id;
        Map<String,?> values=PreferenceManager.getDefaultSharedPreferences(context).getAll();
        Object saved=values.get(key);if(saved instanceof Integer && (Integer)saved>=10 && (Integer)saved<=199)return (Integer)saved;
        Set<Object> used=new HashSet<>();for(String name:values.keySet())if(name.startsWith(prefix))used.add(values.get(name));
        for(int display=10;display<=199;display++)if(!used.contains(display)) {
            if(!PreferenceManager.getDefaultSharedPreferences(context).edit().putInt(key,display).commit())throw new IOException("Could not save the VNC display.");
            return display;
        }
        throw new IOException("No free local VNC display is available.");
    }
    static final class Connection {
        final int port,audioPort; final boolean audioEnabled;
        Connection(int port,int audioPort,boolean audioEnabled){this.port=port;this.audioPort=audioPort;this.audioEnabled=audioEnabled;}
    }
    static Connection start(Context context,DistroCatalog.Variant variant,int width,int height) throws Exception {
        prepare(context,variant);int display=display(context,variant.id);
        DesktopWallpapers.prepare(context,variant,null);
        String password=DesktopSecrets.password(context,variant.id);
        File secret=File.createTempFile("desktop-credential-",".tmp",context.getFilesDir());
        try {
            try(FileOutputStream output=new FileOutputStream(secret)) { output.write((password+"\n").getBytes(StandardCharsets.US_ASCII)); }
            List<String> result=DistroActions.run(context,"distro-desktop.sh","start",variant.id,"configured",String.valueOf(display),String.valueOf(width),String.valueOf(height),"",secret.getAbsolutePath());
            if(!result.contains("RR_DESKTOP_PORT="+(5900+display)))throw new IOException("The desktop did not report a ready VNC connection.");
            int audioPort=0;boolean enabled=result.contains("RR_DESKTOP_AUDIO_ENABLED=1");
            for(String line:result)if(line.startsWith("RR_DESKTOP_AUDIO_PORT="))try{audioPort=Integer.parseInt(line.substring(22));}catch(NumberFormatException ignored){}
            if(audioPort!=6500+display)audioPort=0;
            return new Connection(5900+display,audioPort,enabled);
        } finally { secret.delete(); }
    }
}
