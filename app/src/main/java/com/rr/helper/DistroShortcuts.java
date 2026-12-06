package com.rr.helper;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;
import androidx.preference.PreferenceManager;

import java.util.Collections;
import java.util.UUID;

final class DistroShortcuts {
    static final String TOKEN = "chrootShortcutToken";

    static int logo(String family) {
        switch (family) {
            case "ubuntu": return R.drawable.ic_ubuntu;
            case "debian": return R.drawable.ic_debian;
            case "kali": return R.drawable.ic_kali;
            case "alpine": return R.drawable.ic_alpine;
            case "backbox": return R.drawable.ic_backbox;
            case "centos": return R.drawable.ic_centos;
            case "fedora": return R.drawable.ic_fedora;
            case "parrot": return R.drawable.ic_parrot;
            case "void": return R.drawable.ic_void;
            case "opensuse": case "opensuse-leap": case "opensuse-tumbleweed": return R.drawable.ic_opensuse;
            case "postmarketos": case "pmos": case "nura": return R.drawable.ic_postmarketos;
            default: return R.drawable.ic_linux;
        }
    }

    private static String tokenKey(String id) { return "distro-shortcut-token-" + id; }

    static boolean valid(Context context, DistroCatalog.Variant variant, String token) {
        String expected = PreferenceManager.getDefaultSharedPreferences(context).getString(tokenKey(variant.id), null);
        return token != null && expected != null && expected.equals(token);
    }

    private static String shortLabel(DistroCatalog.Variant variant) {
        if (!variant.id.equals(variant.catalogId)) return variant.label.length()>40 ? variant.label.substring(0,39)+"…" : variant.label;
        if (variant.family.equals("ubuntu")) {
            String codename = variant.catalogId.substring("ubuntu-".length());
            return "Ubuntu " + Character.toUpperCase(codename.charAt(0)) + codename.substring(1);
        }
        if (variant.family.equals("kali")) return variant.catalogId.equals("kali-full") ? "Kali Full" : "Kali Nano";
        return variant.label;
    }

    private static IconCompat icon(Context context, DistroCatalog.Variant variant) {
        Bitmap bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        if (variant.number>=2 && variant.number<=4) {
            Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.argb(55,26,65,105));
            paint.setTypeface(Typeface.create(Typeface.DEFAULT,Typeface.BOLD));
            paint.setTextSize(156);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(String.valueOf(variant.number),110,157,paint);
        }
        Drawable logo = ContextCompat.getDrawable(context, logo(variant.family));
        if (logo == null) throw new IllegalStateException("Distribution logo is unavailable.");
        logo.setBounds(40, 40, 152, 152);
        logo.draw(canvas);
        return IconCompat.createWithAdaptiveBitmap(bitmap);
    }

    static void add(Activity activity, DistroCatalog.Variant variant) {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(activity)) {
            Toast.makeText(activity, R.string.shortcut_unsupported, Toast.LENGTH_LONG).show();
            return;
        }
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(activity);
        String token = preferences.getString(tokenKey(variant.id), null);
        if (token == null) {
            token = UUID.randomUUID().toString();
            preferences.edit().putString(tokenKey(variant.id), token).apply();
        }
        ShortcutInfoCompat shortcut=shortcut(activity,variant,token);
        try {
            ShortcutManagerCompat.updateShortcuts(activity, Collections.singletonList(shortcut));
            boolean requested = ShortcutManagerCompat.requestPinShortcut(activity, shortcut, null);
            Toast.makeText(activity, requested ? R.string.shortcut_confirm : R.string.shortcut_unsupported, Toast.LENGTH_LONG).show();
        } catch (RuntimeException error) {
            Toast.makeText(activity, R.string.shortcut_failed, Toast.LENGTH_LONG).show();
        }
    }

    private static ShortcutInfoCompat shortcut(Context context,DistroCatalog.Variant variant,String token) {
        Intent launch = new Intent(context, ChrootShortcutActivity.class).setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(DistroInstallWorker.ID, variant.id).putExtra(TOKEN, token);
        return new ShortcutInfoCompat.Builder(context, "rr-chroot-" + variant.id)
                .setShortLabel(shortLabel(variant)).setLongLabel(variant.label)
                .setActivity(new ComponentName(context, Mainactivity.class))
                .setIcon(icon(context, variant)).setIntent(launch).build();
    }

    static void refreshArtwork(Context context,java.util.List<DistroInventory.Entry> entries) {
        SharedPreferences preferences=PreferenceManager.getDefaultSharedPreferences(context);
        if(preferences.getBoolean("rr-distro-shortcut-artwork-v2",false))return;
        try {
            java.util.Set<String> present=new java.util.HashSet<>();
            for(ShortcutInfoCompat saved:ShortcutManagerCompat.getShortcuts(context,
                    ShortcutManagerCompat.FLAG_MATCH_PINNED|ShortcutManagerCompat.FLAG_MATCH_DYNAMIC))present.add(saved.getId());
            java.util.List<ShortcutInfoCompat> updates=new java.util.ArrayList<>();
            for(DistroInventory.Entry entry:entries) {
                if(entry.variant==null || !present.contains("rr-chroot-"+entry.variant.id))continue;
                String token=preferences.getString(tokenKey(entry.variant.id),null);
                if(token!=null)updates.add(shortcut(context,entry.variant,token));
            }
            if(updates.isEmpty() || ShortcutManagerCompat.updateShortcuts(context,updates))
                preferences.edit().putBoolean("rr-distro-shortcut-artwork-v2",true).apply();
        } catch(RuntimeException ignored) { /* Retry on the next inventory refresh. */ }
    }
}
