package com.rr.helper;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.text.format.Formatter;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.rr.helper.databinding.LinuxInstallerBinding;


public final class LinuxInstallerActivity extends AppCompatActivity {
    private LinuxInstallerBinding views;
    private String page = "mode";
    private int requestGeneration;
    private PartitionTarget partition;
    private boolean postmarketosMode;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        views = LinuxInstallerBinding.inflate(getLayoutInflater());
        setContentView(views.getRoot());
        views.toolbar.setNavigationOnClickListener(view -> back());
        views.navigation.setSelectedItemId(R.id.nav_installer);
        views.navigation.setOnItemSelectedListener(item -> { navigate(item.getItemId()); return true; });
        views.navigation.setOnItemReselectedListener(item -> navigate(item.getItemId()));
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { back(); }
        });
        String id = getIntent().getStringExtra(DistroInstallWorker.ID);
        if (id != null) {
            navigate(R.id.nav_distros);
        } else showModes();
    }

    private void reset(String next, String title) {
        requestGeneration++;
        page = next;
        views.toolbar.setTitle(title);
        views.content.removeAllViews();
        views.progress.setVisibility(View.GONE);
        views.status.setText("");
    }

    private void choice(String label, String detail, int logo, int color, Runnable action) {
        MaterialCardView card = (MaterialCardView) getLayoutInflater().inflate(R.layout.installer_choice, views.content, false);
        ((android.widget.ImageView) card.findViewById(R.id.choice_logo)).setImageResource(logo);
        ((TextView) card.findViewById(R.id.choice_title)).setText(label);
        ((TextView) card.findViewById(R.id.choice_description)).setText(detail);
        card.setStrokeColor(getColor(color));
        card.setOnClickListener(view -> action.run());
        views.content.addView(card);
    }

    private static int logo(String family) {
        return DistroShortcuts.logo(family);
    }

    private void showModes() {
        partition = null;
        postmarketosMode = false;
        reset("mode", getString(R.string.linux_installer));
        choice(getString(R.string.chroot_local), "/data/local/<distro_name>", R.drawable.ic_linux,
                R.color.outline_red, this::showDistros);
        choice(getString(R.string.mainline_partition), getString(R.string.mainline_partition_description), R.drawable.ic_partition,
                R.color.outline_blue, () -> { postmarketosMode=false; showPartitionModes(); });
        choice(getString(R.string.postmarketos_installer), getString(R.string.postmarketos_installer_description),
                R.drawable.ic_postmarketos, R.color.outline_blue,
                () -> { postmarketosMode=true; showPartitionModes(); });
    }

    private void showPartitionModes() {
        partition=null;
        reset("partitionTarget",getString(postmarketosMode ? R.string.choose_postmarketos_partition : R.string.choose_linux_partition));
        choice(getString(R.string.partition_by_number),"/dev/block/sdaX",R.drawable.ic_partition,R.color.outline_blue,() -> partitionInput(false));
        choice(getString(R.string.partition_by_name),"/dev/block/by-name/X",R.drawable.ic_partition,R.color.outline_blue,() -> partitionInput(true));
    }

    private void partitionInput(boolean named) {
        EditText input=new EditText(this);
        input.setInputType(named ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS : InputType.TYPE_CLASS_NUMBER);
        input.setHint(named ? R.string.partition_name : R.string.partition_number);
        LinearLayout panel=new LinearLayout(this); panel.setOrientation(LinearLayout.VERTICAL);
        int padding=(int)(24*getResources().getDisplayMetrics().density);
        panel.setPadding(padding,0,padding,0); panel.addView(input);
        AlertDialog dialog=UiDialogs.builder(this).setTitle(named ? R.string.partition_by_name : R.string.partition_by_number)
                .setView(panel).setPositiveButton(R.string.inspect_partition,null).setNegativeButton(R.string.cancel,null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                String value=input.getText().toString().trim();
                String path=named ? PartitionPolicy.namedPath(value) : PartitionPolicy.numberedPath(value);
                dialog.dismiss();
                inspectPartition(path);
            } catch (IllegalArgumentException error) {
                input.setError(error.getMessage());
                if (named && PartitionPolicy.protectedName(input.getText().toString().trim())) {
                    UiDialogs.builder(this).setTitle(R.string.protected_partition).setMessage(error.getMessage())
                            .setPositiveButton(android.R.string.ok,null).show();
                }
            }
        });
    }

    private void inspectPartition(String path) {
        int generation=++requestGeneration;
        views.status.setText(R.string.inspecting_partition); views.progress.setVisibility(View.VISIBLE);
        new Thread(() -> {
            PartitionRepository.Info info=null; String failure=null;
            try { info=PartitionRepository.inspect(getApplicationContext(),path); }
            catch (Exception error) { failure=error.getMessage(); }
            PartitionRepository.Info result=info; String error=failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation!=requestGeneration) return;
                views.progress.setVisibility(View.GONE); views.status.setText("");
                if (error!=null || result==null) {
                    UiDialogs.builder(this).setTitle(error!=null && error.toLowerCase(java.util.Locale.ROOT).contains("protect")
                                    ? R.string.protected_partition : R.string.partition_inspection_failed)
                            .setMessage(error==null ? getString(R.string.partition_inspection_failed) : error)
                            .setPositiveButton(android.R.string.ok,null).show();
                } else if (result.empty()) {
                    partition=result.target;
                    choosePartitionDistro();
                } else {
                    AlertDialog.Builder picker=UiDialogs.builder(this).setTitle(result.distroCount>0 ? R.string.existing_linux_found : R.string.partition_not_empty)
                            .setMessage(result.summary()+"\n\n"+getString(R.string.keep_or_format_description))
                            .setPositiveButton(R.string.keep_existing,(dialog,which) -> keepPartition(result))
                            .setNegativeButton(R.string.format_partition,(dialog,which) -> partitioning(result.target));
                    if (result.canAdd) picker.setNeutralButton(R.string.install_another,(dialog,which) -> {
                        partition=result.target;
                        choosePartitionDistro();
                    });
                    picker.show();
                }
            });
        },"linux-partition-inspection").start();
    }

    private void choosePartitionDistro() {
        if (postmarketosMode) fetch(DistroCatalog.find("postmarketos")); else showDistros();
    }

    private void keepPartition(PartitionRepository.Info info) {
        reset("partitionExisting",getString(R.string.keep_existing));
        partition=null;
        choice(info.distroCount>0 ? info.description : getString(R.string.partition_not_empty),info.target.request,
                info.distro==null ? R.drawable.ic_partition : logo(info.distro),R.color.outline_blue,() -> {});
        views.status.setText(R.string.partition_kept);
        MaterialButton open=new MaterialButton(this); open.setText(R.string.open_distros);
        open.setEnabled(false); views.content.addView(open);
        open.setOnClickListener(view -> navigate(R.id.nav_distros));
        new Thread(() -> {
            String failure=null;
            try { DistroInventory.keep(getApplicationContext(),info); }
            catch (Exception error) { failure=error.getMessage(); }
            String error=failure;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !page.equals("partitionExisting")) return;
                open.setEnabled(error==null);
                if (error!=null) views.status.setText(error);
            });
        },"keep-linux-partition").start();
    }

    private void partitioning(PartitionTarget target) {
        startActivity(new Intent(this,Mainactivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(Mainactivity.NAVIGATE_PAGE,R.id.nav_partitioning)
                .putExtra(Mainactivity.PARTITIONING_TARGET,target.request+"\n"+target.device+" · "+target.label));
        finish();
    }

    private void showDistros() {
        reset("distros", getString(R.string.choose_distro));
        if (partition!=null) {
            TextView target=new TextView(this);
            target.setText(getString(R.string.partition_install_target,partition.request,partition.mountBase));
            views.content.addView(target);
        }
        choice("Ubuntu", "Jammy · Noble · Questing · Resolute", R.drawable.ic_ubuntu, R.color.outline_red, () -> variants("ubuntu"));
        choice("Kali Linux", "NetHunter Full · Nano", R.drawable.ic_kali, R.color.outline_blue, () -> variants("kali"));
        choice("Debian", "ARM64 root filesystem", R.drawable.ic_debian, R.color.outline_red, () -> fetch(DistroCatalog.find("debian")));
        choice("Alpine", "3.24.4 · aarch64 minirootfs", R.drawable.ic_alpine, R.color.outline_blue, () -> fetch(DistroCatalog.find("alpine")));
        for (String id : new String[]{"backbox","centos-stream","fedora","parrot","void"}) {
            DistroCatalog.Variant variant=DistroCatalog.find(id);
            choice(variant.label,"AnLinux · ARM64 root filesystem",logo(variant.family),R.color.outline_blue,() -> fetch(variant));
        }
        choice("openSUSE","Leap · Tumbleweed · ARM64",logo("opensuse"),R.color.outline_blue,() -> variants("opensuse"));
    }

    private void variants(String family) {
        reset(family, family.equals("ubuntu") ? getString(R.string.choose_ubuntu) : family.equals("kali") ? getString(R.string.choose_kali) : "Choose openSUSE release");
        for (DistroCatalog.Variant variant : DistroCatalog.VARIANTS) {
            if (variant.family.equals(family)) choice(variant.label, family.equals("kali") && partition==null
                            ? "First install: " + DistroCatalog.KALI_DEFAULT_ROOT + " · additional installs: /data/local/<id>" : variant.target(), logo(family),
                    family.equals("ubuntu") ? R.color.outline_red : R.color.outline_blue, () -> fetch(variant));
        }
    }

    private void fetch(DistroCatalog.Variant variant) {
        PartitionTarget target=partition;
        views.progress.setVisibility(View.VISIBLE);
        views.status.setText(R.string.fetching_distro);
        int generation = ++requestGeneration;
        new Thread(() -> {
            DistroDownloads.Info info = null; Exception failure = null;
            try {
                try { if(DistroInventory.cached(getApplicationContext())==null)DistroInventory.read(getApplicationContext()); } catch (java.io.IOException ignored) {}
                info = DistroDownloads.fetch(DistroInstallations.fresh(getApplicationContext(),variant,target));
            } catch (Exception error) { failure = error; }
            DistroDownloads.Info result = info; Exception error = failure;
            boolean cached = false;
            if (result != null) {
                try { cached = FileDownloads.cachedMatches(new java.io.File("/sdcard/distros", result.filename), result.size, result.digest); }
                catch (java.io.IOException ignored) {}
            }
            boolean alreadyDownloaded = cached;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || generation != requestGeneration) return;
                views.progress.setVisibility(View.GONE);
                views.status.setText("");
                if (error != null) {
                    UiDialogs.builder(this).setTitle(R.string.distro_info_failed).setMessage(error.getMessage())
                            .setPositiveButton(android.R.string.ok, null).show();
                } else confirm(result, alreadyDownloaded);
            });
        }, "distro-info").start();
    }

    private void confirm(DistroDownloads.Info info, boolean alreadyDownloaded) {
        View panel = getLayoutInflater().inflate(R.layout.distro_detail, null);
        panel.findViewById(R.id.installation_name_box).setVisibility(View.VISIBLE);
        EditText name=panel.findViewById(R.id.installation_name_input);
        name.setText(info.variant.label);
        ((android.widget.ImageView) panel.findViewById(R.id.distro_logo)).setImageResource(logo(info.variant.family));
        ((TextView) panel.findViewById(R.id.distro_details)).setText(getString(R.string.distro_info,
                info.variant.label, info.filename, Formatter.formatFileSize(this, info.size),
                "/sdcard/distros/" + info.filename, info.variant.target(), info.url)
                + ("postmarketos".equals(info.variant.family) ? "\n\n" + getString(R.string.postmarketos_download_details) : "")
                + (alreadyDownloaded ? "\n\n" + getString(R.string.distro_saved_archive_found) : ""));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        AlertDialog.Builder builder = UiDialogs.builder(this).setTitle(alreadyDownloaded ? R.string.distro_already_downloaded : R.string.confirm_distro).setView(scroll)
                .setPositiveButton(alreadyDownloaded ? R.string.distro_install_saved : R.string.download_install, null)
                .setNegativeButton(R.string.cancel, null);
        if (alreadyDownloaded) builder.setNeutralButton(R.string.distro_download_again, null);
        AlertDialog dialog = builder.show();
        java.util.function.Consumer<Boolean> begin = redownload -> {
            String label=name.getText().toString().trim();
            if (!DistroInstallations.validName(label)) { name.setError(getString(R.string.installation_name_limit)); return; }
            if (DistroInstallations.nameUsed(this,label,info.variant.id)) { name.setError(getString(R.string.installation_name_used)); return; }
            DistroCatalog.Variant instance=info.variant.withLabel(label);
            dialog.dismiss();
            install(new DistroDownloads.Info(instance,info.url,info.filename,info.size,info.digest,redownload));
        };
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> begin.accept(false));
        if (alreadyDownloaded) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> begin.accept(true));
    }

    private void install(DistroDownloads.Info info) {
        try {
            DistroTransfers.start(this, info);
            navigate(R.id.nav_distros);
        } catch (RuntimeException error) {
            UiDialogs.builder(this).setTitle(R.string.distro_info_failed).setMessage(error.getMessage())
                    .setPositiveButton(android.R.string.ok, null).show();
        }
    }

    private void back() {
        if (page.equals("mode")) navigate(R.id.nav_installer);
        else if (page.equals("partitionTarget") || page.equals("partitionExisting")) showModes();
        else if (page.equals("distros")) { if (partition==null) showModes(); else showPartitionModes(); }
        else showDistros();
    }

    private void navigate(int page) {
        startActivity(new Intent(this, Mainactivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(Mainactivity.NAVIGATE_PAGE, page)); finish();
    }

}
