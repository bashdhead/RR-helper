package com.rr.helper;

import android.content.Intent;
import android.content.SharedPreferences;
import android.text.format.Formatter;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.preference.PreferenceManager;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputLayout;
import com.google.android.material.textfield.TextInputEditText;
import com.topjohnwu.superuser.Shell;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class DistrosPage {
    private static final class LoadState {
        int generation; boolean loading, scanned; String rendered;
        SharedPreferences.OnSharedPreferenceChangeListener listener;
    }
    static void load(Mainactivity activity) { load(activity,false); }
    private static void load(Mainactivity activity,boolean refresh) {
        LinearLayout list=activity.findViewById(R.id.distros_list);
        TextView status=activity.findViewById(R.id.distros_status);
        LoadState state=list.getTag() instanceof LoadState?(LoadState)list.getTag():new LoadState();list.setTag(state);
        bindDownloads(activity, state);
        renderDownloads(activity);
        activity.findViewById(R.id.distros_refresh).setOnClickListener(view -> load(activity,true));
        activity.findViewById(R.id.distros_install).setOnClickListener(view -> activity.startActivity(new Intent(activity,LinuxInstallerActivity.class)));
        List<DistroInventory.Entry> cached=DistroInventory.cached(activity);
        if(!refresh && cached!=null) { render(activity,list,status,state,cached);if(state.scanned||state.loading)return; }
        if(state.loading)return;
        state.loading=true;int generation=++state.generation;
        activity.findViewById(R.id.distros_refresh).setEnabled(false);
        status.setText(R.string.distros_loading);status.setVisibility(View.VISIBLE);
        new Thread(() -> {
            List<DistroInventory.Entry> entries=null;String failure=null;
            try { entries=DistroInventory.read(activity.getApplicationContext()); }
            catch(Exception error) { failure=error.getMessage(); }
            List<DistroInventory.Entry> result=entries;String error=failure;
            activity.runOnUiThread(() -> {
                if(activity.isFinishing() || activity.isDestroyed() || list.getTag()!=state || generation!=state.generation)return;
                state.loading=false;state.scanned=true;activity.findViewById(R.id.distros_refresh).setEnabled(true);
                if(error!=null) { status.setText(error);return; }
                render(activity,list,status,state,result);
            });
        },"installed-distros").start();
    }

    private static void bindDownloads(Mainactivity activity, LoadState state) {
        if (state.listener != null) return;
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(activity);
        state.listener = (saved, key) -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if("rr-distro-operation-generation".equals(key)) {
                state.rendered=null;
                if(activity.findViewById(R.id.distros_page).getVisibility()==View.VISIBLE)load(activity);
                return;
            }
            if (key != null && key.startsWith(DistroTransfers.PREFIX)) renderDownloads(activity);
            if(key!=null && (key.startsWith("rr-desktop-state-") || key.startsWith("rr-desktop-busy-"))) {
                String id=key.substring(key.startsWith("rr-desktop-state-")?"rr-desktop-state-".length():"rr-desktop-busy-".length());
                LinearLayout cards=activity.findViewById(R.id.distros_list);View card=cards.findViewWithTag(id);
                if(card!=null)DesktopUi.refresh(activity,card,id,true);
            }
            if ("rr-installed-systems-cache-v1".equals(key) || (key != null && key.startsWith("rr-distro-installed-"))) {
                if (activity.findViewById(R.id.distros_page).getVisibility() == View.VISIBLE) load(activity);
            }
        };
        preferences.registerOnSharedPreferenceChangeListener(state.listener);
        activity.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override public void onResume(LifecycleOwner owner) { renderDownloads(activity); load(activity); }
            @Override public void onDestroy(LifecycleOwner owner) {
                preferences.unregisterOnSharedPreferenceChangeListener(state.listener);
                owner.getLifecycle().removeObserver(this);
            }
        });
    }

    private static void renderDownloads(Mainactivity activity) {
        LinearLayout list = activity.findViewById(R.id.distros_downloads);
        List<DistroTransfer> transfers = DistroTransfers.all(activity);
        activity.findViewById(R.id.distros_downloads_title).setVisibility(transfers.isEmpty() ? View.GONE : View.VISIBLE);
        java.util.Set<String> present = new java.util.HashSet<>();
        for (DistroTransfer transfer : transfers) {
            String id = transfer.info.variant.id; present.add(id);
            View card = list.findViewWithTag(id);
            if (card == null) {
                card = activity.getLayoutInflater().inflate(R.layout.distro_download_card, list, false);
                card.setTag(id); list.addView(card);
                card.findViewById(R.id.download_toggle).setOnClickListener(view -> {
                    DistroTransfer current = DistroTransfers.get(activity, id);
                    if (current == null) return;
                    if (current.resumable()) DistroTransfers.resume(activity, id);
                    else DistroTransfers.pause(activity, id);
                });
                card.findViewById(R.id.download_cancel).setOnClickListener(view -> DistroTransfers.cancel(activity, id));
            }
            ((ImageView) card.findViewById(R.id.download_logo)).setImageResource(DistroShortcuts.logo(transfer.info.variant.family));
            ((TextView) card.findViewById(R.id.download_name)).setText(transfer.info.variant.label);
            int label;
            switch (transfer.state) {
                case PAUSED: label = R.string.distro_download_paused; break;
                case FAILED: label = R.string.distro_download_failed; break;
                case DOWNLOADING: label = R.string.distro_downloading; break;
                case VERIFYING: label = R.string.distro_download_verifying; break;
                case INSTALLING: label = R.string.distro_download_installing; break;
                default: label = R.string.distro_download_queued;
            }
            ((TextView) card.findViewById(R.id.download_status)).setText(activity.getString(label)
                    + (transfer.error == null ? "" : "\n" + transfer.error));
            int percent = (int) (transfer.bytes * 100 / Math.max(1, transfer.info.size));
            ((TextView) card.findViewById(R.id.download_bytes)).setText(activity.getString(R.string.distro_download_progress,
                    Formatter.formatFileSize(activity, transfer.bytes), Formatter.formatFileSize(activity, transfer.info.size), percent));
            ((TextView) card.findViewById(R.id.download_target)).setText(activity.getString(R.string.distro_download_target, transfer.info.variant.target()));
            LinearProgressIndicator progress = card.findViewById(R.id.download_progress);
            boolean indeterminate = transfer.state == DistroTransfer.State.INSTALLING || transfer.state == DistroTransfer.State.VERIFYING;
            if (progress.isIndeterminate() != indeterminate) {
                progress.setVisibility(View.INVISIBLE); progress.setIndeterminate(indeterminate); progress.setVisibility(View.VISIBLE);
            }
            if (!indeterminate) progress.setProgressCompat(percent, false);
            MaterialButton toggle = card.findViewById(R.id.download_toggle);
            toggle.setVisibility(transfer.state == DistroTransfer.State.INSTALLING ? View.GONE : View.VISIBLE);
            toggle.setText(transfer.state == DistroTransfer.State.PAUSED ? R.string.distro_download_resume
                    : transfer.state == DistroTransfer.State.FAILED ? R.string.distro_download_retry : R.string.distro_download_pause);
        }
        for (int i = list.getChildCount() - 1; i >= 0; i--) {
            if (!present.contains((String) list.getChildAt(i).getTag())) list.removeViewAt(i);
        }
    }
    private static void render(Mainactivity activity,LinearLayout list,TextView status,LoadState state,List<DistroInventory.Entry> entries) {
        status.setText(entries.isEmpty()?activity.getString(R.string.distros_empty):"");status.setVisibility(View.VISIBLE);
        String signature=DistroInventory.signature(activity);
        if(signature!=null && signature.equals(state.rendered))return;
        list.removeAllViews();for(DistroInventory.Entry entry:entries)add(activity,list,entry);
        state.rendered=signature;
    }

    private static void add(Mainactivity activity,LinearLayout list,DistroInventory.Entry entry) {
        MaterialCardView card=(MaterialCardView)activity.getLayoutInflater().inflate(R.layout.distro_card,list,false);
        card.setTag(entry.variant==null?entry.request:entry.variant.id);
        ((ImageView)card.findViewById(R.id.installed_logo)).setImageResource(entry.windows?R.drawable.ic_windows:DistroShortcuts.logo(entry.variant==null?"linux":entry.variant.family));
        ((TextView)card.findViewById(R.id.installed_name)).setText(entry.label);
        String location=entry.request.isEmpty()||entry.request.equals(entry.root)?entry.root:entry.request+"\n"+entry.root;
        ((TextView)card.findViewById(R.id.installed_path)).setText(location+(entry.filesystem.isEmpty()?"":"\nFilesystem: "+entry.filesystem)
                +(!entry.exported || entry.sharedHomes.isEmpty()?"":"\n"+activity.getString(R.string.shared_home_folders,entry.sharedHomes)));
        ((TextView)card.findViewById(R.id.installed_kind)).setText(entry.windows?"Windows":entry.variant==null?"Linux partition":activity.getString(entry.variant.partition==null?R.string.installed_local:R.string.installed_partition));
        TextView status=card.findViewById(R.id.installed_status);
        status.setText(!entry.available?R.string.installed_unavailable:entry.running?R.string.installed_running:entry.mounted?R.string.installed_mounted:R.string.installed_stopped);
        List<MaterialButton> controls=new ArrayList<>();
        if (!entry.windows && entry.variant==null) {
            card.findViewById(R.id.installed_linux_actions).setVisibility(View.GONE);
            status.setText(entry.detail);list.addView(card);return;
        }
        if (entry.windows) {
            card.findViewById(R.id.installed_linux_actions).setVisibility(View.GONE);
            MaterialButton mount=card.findViewById(R.id.installed_windows_mount); controls.add(mount);
            mount.setVisibility(View.VISIBLE); mount.setText(entry.mounted?R.string.unmount_title:R.string.mount_title);
            mount.setOnClickListener(view -> perform(activity,card,status,controls,R.string.wait,() -> {
                Shell.Result result=WindowsMount.run(activity.getApplicationContext(),entry.mounted?"unmount":"mount");
                if (!result.isSuccess()) throw new IOException(WindowsMount.message(result));
                return null;
            },ignored -> {
                DistroInventory.updateWindows(activity.getApplicationContext(),!entry.mounted);
                Toast.makeText(activity,entry.mounted?R.string.windows_unmounted:R.string.windows_mounted,Toast.LENGTH_SHORT).show();
                load(activity);
            }));
        } else {
            MaterialButton launch=card.findViewById(R.id.installed_launch),shortcut=card.findViewById(R.id.installed_shortcut),
                    shutdown=card.findViewById(R.id.installed_shutdown),unmount=card.findViewById(R.id.installed_unmount),delete=card.findViewById(R.id.installed_delete),export=card.findViewById(R.id.installed_export);
            controls.add(launch); controls.add(shortcut); controls.add(shutdown); controls.add(unmount); controls.add(delete);controls.add(export);
            export.setText(activity.getString(entry.exported?R.string.unmount_distro_root:R.string.mount_distro_root,"/sdcard/"+entry.sharedFolder));
            export.setOnClickListener(view -> perform(activity,card,status,controls,R.string.wait,() -> {
                java.util.Map<String,String> values=DistroExports.mount(activity.getApplicationContext(),entry.variant,entry.exported);
                return values.getOrDefault("folder",entry.sharedFolder);
            },folder -> {
                Toast.makeText(activity,activity.getString(entry.exported?R.string.distro_root_unmounted:R.string.distro_root_mounted,"/sdcard/"+folder),Toast.LENGTH_SHORT).show();
                load(activity);
            }));
            Integer activeOperation=DistroOperations.message(entry.variant.id);
            for (MaterialButton button : controls) button.setEnabled(entry.available && activeOperation==null);
            if(activeOperation!=null)status.setText(activeOperation);
            DesktopUi.bind(activity,card,entry);
            launch.setOnClickListener(view -> activity.launchDistro(entry.variant));
            shortcut.setOnClickListener(view -> DistroShortcuts.add(activity,entry.variant));
            shutdown.setOnClickListener(view -> stop(activity,card,status,controls,entry.variant,false));
            unmount.setOnClickListener(view -> stop(activity,card,status,controls,entry.variant,true));
            delete.setOnClickListener(view -> perform(activity,card,status,controls,R.string.delete_checking,
                    () -> DistroActions.checkDelete(activity.getApplicationContext(),entry.variant),
                    token -> {
                        status.setText(activity.getString(R.string.distro_unmounted,entry.variant.label));
                        confirmDelete(activity,card,status,controls,entry.variant,token);
                    }));
        }
        list.addView(card);
    }

    private static void stop(Mainactivity activity,View card,TextView status,List<MaterialButton> controls,DistroCatalog.Variant variant,boolean unmount) {
        perform(activity,card,status,controls,unmount?R.string.unmounting_distro:R.string.shutting_down_chroot,() -> {
            DistroActions.stop(activity.getApplicationContext(),variant,unmount); return null;
        },ignored -> {
            Toast.makeText(activity,activity.getString(unmount?R.string.distro_unmounted:R.string.distro_stopped,variant.label),Toast.LENGTH_SHORT).show();
            load(activity);
        });
    }

    private static void confirmDelete(Mainactivity activity,View card,TextView status,List<MaterialButton> controls,DistroCatalog.Variant variant,String token) {
        LinearLayout panel=new LinearLayout(activity); panel.setOrientation(LinearLayout.VERTICAL);
        int padding=(int)(24*activity.getResources().getDisplayMetrics().density);
        panel.setPadding(padding,0,padding,0);
        TextView message=new TextView(activity);
        if(variant.partition!=null && variant.partition.imageOffset>0)
            message.setText(activity.getString(R.string.delete_image_confirm_message,variant.partition.request,variant.partition.uuid,variant.target()));
        else message.setText(activity.getString(R.string.delete_confirm_message,variant.target()));
        panel.addView(message);
        TextInputLayout box=new TextInputLayout(activity); box.setHint(activity.getString(R.string.delete_confirm_hint));
        EditText input=new TextInputEditText(activity); input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(input,new LinearLayout.LayoutParams(-1,-2)); panel.addView(box,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog dialog=UiDialogs.builder(activity).setTitle(activity.getString(R.string.delete_confirm_title,variant.label))
                .setView(panel).setPositiveButton(R.string.delete_distro,null).setNegativeButton(R.string.cancel,null).show();
        android.widget.Button confirm=dialog.getButton(AlertDialog.BUTTON_POSITIVE); confirm.setEnabled(false);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence text,int start,int before,int count) { confirm.setEnabled("confirm".contentEquals(text)); }
            @Override public void afterTextChanged(Editable text) {}
        });
        confirm.setOnClickListener(view -> {
            if (!"confirm".equals(input.getText().toString())) { box.setError(activity.getString(R.string.delete_confirm_required)); return; }
            dialog.dismiss();
            perform(activity,card,status,controls,R.string.deleting_distro,() -> {
                DistroActions.delete(activity.getApplicationContext(),variant,token); return null;
            },ignored -> {
                Toast.makeText(activity,activity.getString(R.string.distro_deleted,variant.label),Toast.LENGTH_LONG).show(); load(activity);
            });
        });
    }

    private interface Operation { String run() throws IOException; }
    private interface Completed { void run(String value); }
    private static void perform(Mainactivity activity,View card,TextView status,List<MaterialButton> controls,int message,Operation operation,Completed completed) {
        String operationId=String.valueOf(card.getTag());
        if(!DistroOperations.begin(operationId,message)) {
            Toast.makeText(activity,R.string.distro_operation_busy,Toast.LENGTH_SHORT).show();return;
        }
        for (MaterialButton button : controls) button.setEnabled(false);
        status.setText(message);
        View currentCard=((LinearLayout)activity.findViewById(R.id.distros_list)).findViewWithTag(operationId);
        if(currentCard!=null && currentCard!=card) {
            for(int id:new int[]{R.id.installed_launch,R.id.installed_shortcut,R.id.installed_shutdown,R.id.installed_unmount,R.id.installed_delete,R.id.installed_export,R.id.installed_windows_mount}) {
                View button=currentCard.findViewById(id);if(button!=null)button.setEnabled(false);
            }
            ((TextView)currentCard.findViewById(R.id.installed_status)).setText(message);
        }
        new Thread(() -> {
            String value=null,failure=null;
            try { value=operation.run(); }
            catch (Exception error) { failure=error.getMessage()==null?activity.getString(R.string.distro_operation_failed):error.getMessage(); }
            String result=value,error=failure;
            activity.runOnUiThread(() -> {
                DistroOperations.finish(operationId);
                PreferenceManager.getDefaultSharedPreferences(activity.getApplicationContext()).edit()
                        .putLong("rr-distro-operation-generation",System.nanoTime()).apply();
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (activity.findViewById(R.id.distros_page).getVisibility()!=View.VISIBLE) return;
                if (error==null) completed.run(result);
                else {
                    View live=((LinearLayout)activity.findViewById(R.id.distros_list)).findViewWithTag(operationId);
                    if(live!=null)((TextView)live.findViewById(R.id.installed_status)).setText(error);
                    UiDialogs.builder(activity).setTitle(R.string.distro_operation_failed).setMessage(error).setPositiveButton(android.R.string.ok,null).show();
                }
            });
        },"distro-operation").start();
    }
}
