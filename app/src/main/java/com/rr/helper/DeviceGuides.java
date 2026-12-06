package com.rr.helper;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.view.LayoutInflater;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.rr.helper.databinding.ActivitymainBinding;

/** Device artwork and guide destinations from M3K Helper. See assets/notices/M3K-Helper.txt. */
final class DeviceGuides {
    private static final class Device {
        final String name;
        final int image;
        final String guide;
        final String telegram;
        final String drivers;
        final String uefi;
        final String[] codes;

        Device(String name, int image, String guide, String telegram, String drivers,
               String uefi, String... codes) {
            this.name = name;
            this.image = image;
            this.guide = guide;
            this.telegram = telegram;
            this.drivers = drivers;
            this.uefi = uefi;
            this.codes = codes;
        }

        boolean matches(String device) {
            for (String code : codes) {
                if (code.equalsIgnoreCase(device)) return true;
            }
            return false;
        }
    }

    private static final String MIATOLL_GUIDE = "https://github.com/woa-miatoll/Port-Windows-11-Redmi-Note-9-Pro";
    private static final String MIATOLL_GROUP = "http://t.me/woamiatoll";
    private static final String MIATOLL_DRIVERS = "https://github.com/woa-miatoll/Miatoll-Releases/releases/latest";
    private static final String RAPHAEL_GUIDE = "https://github.com/graphiks/woa-raphael";
    private static final String RAPHAEL_GROUP = "https://t.me/woaraphael";
    private static final String RAPHAEL_DRIVERS = "https://github.com/woa-raphael/raphael-drivers/releases/latest";
    private static final String RAPHAEL_UEFI = "https://github.com/woa-raphael/woa-raphael/releases/tag/raphael-uefi";
    private static final String LG_GROUP = "https://t.me/lgedevices";
    private static final String LG_V50S_DRIVERS = "https://github.com/n00b69/woa-mh2lm5g/releases/tag/Drivers";
    private static final String LG_V50S_UEFI = "https://github.com/n00b69/woa-mh2lm5g/releases/tag/UEFI";
    private static final Device[] DEVICES = {
        new Device("POCO X3 Pro", R.drawable.vayu,
                "https://github.com/WaLoVayu/POCOX3Pro-Windows-Guides", "https://t.me/WaLoVayu",
                "https://github.com/remtrik-stuff/POCOX3Pro-Windows-Releases/releases/latest", null,
                "vayu", "bhima"),
        new Device("POCO F1", R.drawable.beryllium,
                "https://github.com/n00b69/woa-beryllium", "https://t.me/WinOnF1",
                "https://github.com/n00b69/woa-beryllium/releases/tag/Drivers",
                "https://github.com/n00b69/woa-beryllium/releases/tag/UEFI", "beryllium"),
        new Device("POCO X3 NFC", R.drawable.vayu,
                "https://github.com/woa-surya/POCOX3NFC-Guides", null, null, null,
                "surya", "karna"),
        new Device("Redmi Note 9 Pro", R.drawable.miatoll,
                MIATOLL_GUIDE, MIATOLL_GROUP, MIATOLL_DRIVERS, null,
                "miatoll", "durandal", "curtana_india", "joyeuse", "miatoll_mainline"),
        new Device("Redmi Note 9S", R.drawable.miatoll,
                MIATOLL_GUIDE, MIATOLL_GROUP, MIATOLL_DRIVERS, null, "curtana"),
        new Device("Redmi Note 9 Pro Max", R.drawable.miatoll,
                MIATOLL_GUIDE, MIATOLL_GROUP, MIATOLL_DRIVERS, null, "excalibur"),
        new Device("POCO M2 Pro", R.drawable.miatoll,
                MIATOLL_GUIDE, MIATOLL_GROUP, MIATOLL_DRIVERS, null, "gram"),
        new Device("Xiaomi Pad 5", R.drawable.nabu,
                "https://github.com/erdilS/Port-Windows-11-Xiaomi-Pad-5", "https://t.me/nabuwoa",
                "https://github.com/remtrik-stuff/MiPad5-Windows-Releases/releases/latest", null, "nabu"),
        new Device("Xiaomi Mi 9T Pro", R.drawable.raphael,
                RAPHAEL_GUIDE, RAPHAEL_GROUP, RAPHAEL_DRIVERS, RAPHAEL_UEFI, "raphael"),
        new Device("Redmi K20 Pro", R.drawable.raphael,
                RAPHAEL_GUIDE, RAPHAEL_GROUP, RAPHAEL_DRIVERS, RAPHAEL_UEFI, "raphaelin"),
        new Device("Redmi K20 Pro Premium", R.drawable.raphael,
                RAPHAEL_GUIDE, RAPHAEL_GROUP, RAPHAEL_DRIVERS, RAPHAEL_UEFI, "raphaels"),
        new Device("Xiaomi Mi 9", R.drawable.cepheus,
                "https://github.com/ivnvrvnn/Port-Windows-XiaoMI-9", "https://t.me/woacepheus",
                "https://github.com/qaz6750/XiaoMi9-Drivers/releases/latest", null, "cepheus"),
        new Device("LG G8", R.drawable.alpha,
                "https://github.com/n00b69/woa-alphaplus", LG_GROUP,
                "https://github.com/n00b69/woa-alphaplus/releases/tag/Drivers",
                "https://github.com/n00b69/woa-alphaplus/releases/tag/UEFI", "alpha", "alphalm"),
        new Device("LG G8S", R.drawable.beta,
                "https://github.com/n00b69/woa-betalm", LG_GROUP,
                "https://github.com/n00b69/woa-betalm/releases/tag/Drivers",
                "https://github.com/n00b69/woa-betalm/releases/tag/UEFI", "beta", "betalm"),
        new Device("LG G8X", R.drawable.mh2,
                "https://github.com/n00b69/woa-mh2lm", LG_GROUP, LG_V50S_DRIVERS,
                "https://github.com/n00b69/woa-mh2lm/releases/tag/UEFI", "mh2", "mh2lm"),
        new Device("LG V50", R.drawable.flashlm,
                "https://github.com/n00b69/woa-flashlmdd", LG_GROUP, LG_V50S_DRIVERS,
                LG_V50S_UEFI, "flash", "flashlm", "flashlmdd"),
        new Device("LG V50S", R.drawable.mh2,
                "https://github.com/n00b69/woa-mh2lm5g", LG_GROUP, LG_V50S_DRIVERS,
                LG_V50S_UEFI, "mh2lm5g"),
        new Device("Samsung Galaxy A52s", R.drawable.a52sxq,
                "https://github.com/woa-a52s/Samsung-A52s-5G-Guides", "https://t.me/a52sxq_uefi",
                "https://github.com/woa-a52s/Samsung-A52s-5G-Releases/releases/latest", null, "a52sxq"),
        new Device("Samsung Galaxy S10", R.drawable.beyond1,
                null, "https://t.me/woahelperchat", null, null, "beyond1"),
        new Device("OnePlus 7 Pro", R.drawable.guacamole,
                null, "https://t.me/onepluswoachat", null, null, "guacamole", "OnePlus7Pro"),
        new Device("OnePlus 7T Pro", R.drawable.hotdog,
                null, "https://t.me/onepluswoachat", null, null, "hotdog", "OnePlus7TPro")
    };

    private static Device currentDevice() {
        for (Device device : DEVICES) {
            if (device.matches(Build.DEVICE)) return device;
        }
        return null;
    }

    static String uefiReleaseUrl() {
        Device device = currentDevice();
        return device == null ? null : device.uefi != null ? device.uefi : device.drivers;
    }

    static boolean isVayu() {
        Device device = currentDevice();
        return device != null && ("vayu".equalsIgnoreCase(Build.DEVICE)
                || "bhima".equalsIgnoreCase(Build.DEVICE));
    }

    static void bind(Activity activity, ActivitymainBinding views) {
        Device current = currentDevice();
        views.deviceImage.setImageResource(current == null ? R.drawable.ic_device_unknown : current.image);
        views.deviceName.setText(current == null ? Build.MODEL : current.name);
        views.deviceModel.setText(current == null ? Build.DEVICE :
                activity.getString(R.string.device_model_code, Build.MODEL, Build.DEVICE));
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        activity.getSystemService(ActivityManager.class).getMemoryInfo(memory);
        views.devicePlatform.setText(activity.getString(R.string.device_platform,
                Build.VERSION.RELEASE, memory.totalMem / (1024.0 * 1024 * 1024)));
        views.deviceKernel.setText(activity.getString(R.string.device_kernel, System.getProperty("os.version")));

        LinearLayout list = views.guideList;
        String deviceName = current == null ? Build.MODEL : current.name;
        addHeading(list, deviceName);
        if (current == null) {
            addHeading(list, activity.getString(R.string.guide_no_links));
            return;
        }

        int links = 0;
        if (current.guide != null) {
            addLink(activity, list, R.string.guide_installation, deviceName, current.guide);
            links++;
        }
        if (current.telegram != null) {
            addLink(activity, list, R.string.guide_telegram, deviceName, current.telegram);
            links++;
        }
        if (current.drivers != null) {
            int title = current.uefi == null ? R.string.guide_drivers_uefi : R.string.guide_drivers;
            addLink(activity, list, title, deviceName, current.drivers);
            links++;
        }
        if (current.uefi != null) {
            addLink(activity, list, R.string.guide_uefi, deviceName, current.uefi);
            links++;
        }
        if (links == 0) {
            addHeading(list, activity.getString(R.string.guide_no_links));
        }
    }

    private static void addHeading(LinearLayout list, String title) {
        TextView heading = (TextView) LayoutInflater.from(list.getContext()).inflate(R.layout.guide_heading, list, false);
        heading.setText(title);
        androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);
        list.addView(heading);
    }

    private static void addLink(Activity activity, LinearLayout list, int title, String deviceName, String url) {
        TextView row = (TextView) LayoutInflater.from(list.getContext()).inflate(R.layout.guide_link, list, false);
        row.setText(activity.getString(title, deviceName));
        row.setOnClickListener(view -> {
            Uri uri = Uri.parse(url);
            if (isTelegramLink(uri)) {
                Uri telegramUri = uri.buildUpon().scheme("https").authority("t.me").build();
                Intent telegram = new Intent(Intent.ACTION_VIEW, telegramUri);
                PackageManager packages = activity.getPackageManager();
                List<ResolveInfo> handlers = packages.queryIntentActivities(telegram, PackageManager.MATCH_ALL);
                handlers.sort(new ResolveInfo.DisplayNameComparator(packages));
                List<Intent> choices = new ArrayList<>();
                List<String> labels = new ArrayList<>();
                Set<String> included = new LinkedHashSet<>();
                for (ResolveInfo handler : handlers) {
                    if (included.add(handler.activityInfo.packageName)) {
                        choices.add(new Intent(telegram).setComponent(new ComponentName(
                                handler.activityInfo.packageName, handler.activityInfo.name)));
                        labels.add(handler.loadLabel(packages).toString());
                    }
                }
                try {
                    if (choices.isEmpty()) throw new ActivityNotFoundException();
                    UiDialogs.builder(activity).setTitle(R.string.telegram_chooser_title)
                            .setItems(labels.toArray(new String[0]), (dialog, selected) -> {
                                try { activity.startActivity(choices.get(selected)); }
                                catch (ActivityNotFoundException error) {
                                    Toast.makeText(activity, R.string.browser_missing, Toast.LENGTH_LONG).show();
                                }
                            }).setNegativeButton(R.string.cancel, null).show();
                    return;
                } catch (ActivityNotFoundException ignored) {
                }
            }
            try {
                view.getContext().startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (ActivityNotFoundException error) {
                Toast.makeText(view.getContext(), R.string.browser_missing, Toast.LENGTH_LONG).show();
            }
        });
        list.addView(row);
    }

    private static boolean isTelegramLink(Uri uri) {
        String host = uri.getHost();
        return host != null && (host.equalsIgnoreCase("t.me")
                || host.equalsIgnoreCase("telegram.me")
                || host.equalsIgnoreCase("telegram.dog"));
    }
}
