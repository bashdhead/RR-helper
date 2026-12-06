package com.rr.helper;

import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.Display;
import android.view.Gravity;
import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.PreferenceManager;
import com.google.android.material.card.MaterialCardView;

final class DesktopUi {
    static boolean busy(android.content.Context context,String id) {return DesktopInstallWorker.busy(context,id);}
    static void bind(Mainactivity activity,View card,DistroInventory.Entry entry) {
        card.findViewById(R.id.installed_desktop).setOnClickListener(view -> choose(activity,entry.variant));
        card.findViewById(R.id.installed_vnc).setOnClickListener(view -> connect(activity,entry.variant));
        card.findViewById(R.id.installed_desktop_cancel).setOnClickListener(view -> {
            try { DesktopInstallWorker.requestCancel(activity.getApplicationContext(),entry.variant.id); Toast.makeText(activity,"Cancellation requested; the active package transaction will finish safely.",Toast.LENGTH_LONG).show(); }
            catch(Exception error){showError(activity,error.getMessage());}
        });
        refresh(activity,card,entry.variant.id,entry.available);
    }
    static void refresh(Mainactivity activity,View card,String id,boolean available) {
        boolean running=busy(activity,id);
        View status=card.findViewById(R.id.installed_desktop_status);
        if(status instanceof TextView) {
            ((TextView)status).setText(PreferenceManager.getDefaultSharedPreferences(activity)
                    .getString(DesktopInstallWorker.stateKey(id), "Preparing desktop…"));
            status.setVisibility(running?View.VISIBLE:View.GONE);
        }
        View cancel=card.findViewById(R.id.installed_desktop_cancel); if(cancel!=null){cancel.setVisibility(running?View.VISIBLE:View.GONE);cancel.setEnabled(running);}
        for(int button:new int[]{R.id.installed_desktop,R.id.installed_vnc,R.id.installed_delete,R.id.installed_shutdown,R.id.installed_unmount})card.findViewById(button).setEnabled(available&&!running);
    }
    private static void choose(Mainactivity activity,DistroCatalog.Variant variant) {
        LinearLayout list=new LinearLayout(activity);list.setOrientation(LinearLayout.VERTICAL);int pad=(int)(8*activity.getResources().getDisplayMetrics().density);list.setPadding(pad,0,pad,0);
        AlertDialog dialog=UiDialogs.builder(activity).setTitle("Install desktop · "+variant.label).setView(list).setNegativeButton(android.R.string.cancel,null).create();
        for(DesktopCatalog.Desktop desktop:DesktopCatalog.ALL){
            MaterialCardView card=new MaterialCardView(activity);card.setRadius(4*activity.getResources().getDisplayMetrics().density);card.setCardElevation(0);card.setStrokeWidth((int)(1*activity.getResources().getDisplayMetrics().density));card.setStrokeColor(Color.rgb(35,105,210));card.setUseCompatPadding(true);
            LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(pad,pad,pad,pad);
            TextView title=new TextView(activity);title.setText(desktop.label);title.setTextSize(16);title.setTextColor(Color.rgb(20,85,190));title.setTypeface(null,Typeface.BOLD);body.addView(title);
            TextView detail=new TextView(activity);detail.setText(desktop.detail);body.addView(detail);card.addView(body);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,0,0,pad);list.addView(card,lp);
            card.setOnClickListener(v->{dialog.dismiss();preview(activity,variant,desktop);});
        }
        MaterialCardView discoverCard=new MaterialCardView(activity);discoverCard.setRadius(4*activity.getResources().getDisplayMetrics().density);discoverCard.setCardElevation(0);discoverCard.setStrokeWidth((int)(1*activity.getResources().getDisplayMetrics().density));discoverCard.setStrokeColor(Color.rgb(35,105,210));discoverCard.setUseCompatPadding(true);
        LinearLayout discoverBody=new LinearLayout(activity);discoverBody.setOrientation(LinearLayout.VERTICAL);discoverBody.setPadding(pad,pad,pad,pad);
        TextView discoverTitle=new TextView(activity);discoverTitle.setText("Find installed desktops");discoverTitle.setTextSize(16);discoverTitle.setTextColor(Color.rgb(20,85,190));discoverTitle.setTypeface(null,Typeface.BOLD);discoverBody.addView(discoverTitle);
        TextView discoverDetail=new TextView(activity);discoverDetail.setText("Scan this distro and install only missing VNC components");discoverBody.addView(discoverDetail);discoverCard.addView(discoverBody);
        LinearLayout.LayoutParams discoverLp=new LinearLayout.LayoutParams(-1,-2);discoverLp.setMargins(0,0,0,pad);list.addView(discoverCard,discoverLp);
        discoverCard.setOnClickListener(v->{dialog.dismiss();discover(activity,variant);});
        dialog.show();
    }
    private static void discover(Mainactivity activity, DistroCatalog.Variant variant) {
        AlertDialog wait=UiDialogs.builder(activity).setTitle("Searching installed desktops").setMessage("Checking desktop sessions and Linux VNC components…").setNegativeButton("Close",null).setCancelable(false).show();
        new Thread(()->{
            DesktopDiscovery found=null;String failure=null;
            try { found=DesktopRepository.discover(activity.getApplicationContext(),variant);VncInstaller.ensureInstalled(activity.getApplicationContext()); }
            catch(Exception error){failure=error.getMessage();}
            DesktopDiscovery result=found;String error=failure;
            activity.runOnUiThread(()->{
                if(activity.isFinishing()||activity.isDestroyed()||!wait.isShowing())return;wait.dismiss();
                if(error!=null){showError(activity,error);return;}
                if(result.desktops.isEmpty()){showError(activity,"No supported desktop session was found in this distro. Install one of the seven desktop options first.");return;}
                showDiscoveryResult(activity,variant,result);
            });
        },"discover-installed-desktops").start();
    }
    private static void showDiscoveryResult(Mainactivity activity,DistroCatalog.Variant variant,DesktopDiscovery result) {
        int pad=(int)(10*activity.getResources().getDisplayMetrics().density);
        int stroke=Math.max(1,(int)(activity.getResources().getDisplayMetrics().density));
        LinearLayout cards=new LinearLayout(activity);cards.setOrientation(LinearLayout.VERTICAL);cards.setPadding(pad,0,pad,0);
        android.widget.ScrollView scroll=new android.widget.ScrollView(activity);scroll.addView(cards);
        int saved=result.desktops.indexOf(PreferenceManager.getDefaultSharedPreferences(activity).getString(DesktopInstallWorker.choiceKey(variant.id),null));
        int[] selected={saved<0?0:saved};
        MaterialCardView[] cardViews=new MaterialCardView[result.desktops.size()];
        RadioButton[] radios=new RadioButton[result.desktops.size()];
        for(int i=0;i<result.desktops.size();i++) {
            DesktopCatalog.Desktop desktop=DesktopCatalog.find(result.desktops.get(i));
            MaterialCardView card=new MaterialCardView(activity);cardViews[i]=card;
            card.setRadius(5*activity.getResources().getDisplayMetrics().density);card.setCardElevation(0);
            card.setStrokeWidth(stroke);card.setUseCompatPadding(true);
            LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(pad,pad/2,pad,pad/2);
            LinearLayout textColumn=new LinearLayout(activity);textColumn.setOrientation(LinearLayout.VERTICAL);
            TextView title=new TextView(activity);title.setText(desktop.label);title.setTextSize(16);title.setTypeface(null,Typeface.BOLD);title.setTextColor(Color.rgb(20,85,190));textColumn.addView(title);
            TextView detail=new TextView(activity);detail.setText(desktop.detail);textColumn.addView(detail);
            LinearLayout.LayoutParams textLp=new LinearLayout.LayoutParams(0,-2,1);row.addView(textColumn,textLp);
            RadioButton radio=new RadioButton(activity);radios[i]=radio;radio.setFocusable(false);radio.setClickable(false);row.addView(radio);
            card.addView(row);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,0,0,pad);cards.addView(card,lp);
            final int index=i;card.setOnClickListener(v->{selected[0]=index;updateDesktopCards(cardViews,radios,selected[0],stroke);});
            radio.setOnClickListener(v->{selected[0]=index;updateDesktopCards(cardViews,radios,selected[0],stroke);});
        }
        updateDesktopCards(cardViews,radios,selected[0],stroke);
        String status=result.vncReady?"Linux VNC components are ready.":"Missing Linux VNC components: "+(result.missing.isEmpty()?"package metadata did not identify them.":android.text.TextUtils.join(", ",result.missing));
        AlertDialog dialog=UiDialogs.builder(activity).setTitle("Choose desktop for VNC · "+result.manager).setMessage(status)
                .setView(scroll)
                .setPositiveButton(result.vncReady?"Use selected":"Install VNC and use",null)
                .setNegativeButton(android.R.string.cancel,null).create();
        dialog.setOnShowListener(ignored->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String desktop=result.desktops.get(selected[0]);dialog.dismiss();
            if(result.vncReady)selectDiscovered(activity,variant,desktop);
            else repairDiscovered(activity,variant,desktop);
        }));
        dialog.show();
    }
    private static void updateDesktopCards(MaterialCardView[] cards,RadioButton[] radios,int selected,int stroke) {
        for(int i=0;i<cards.length;i++) {
            boolean active=i==selected;cards[i].setStrokeColor(active?Color.rgb(25,105,220):Color.rgb(155,165,180));
            radios[i].setChecked(active);cards[i].setCardBackgroundColor(active?Color.rgb(239,246,255):Color.WHITE);
        }
    }
    private static void selectDiscovered(Mainactivity activity,DistroCatalog.Variant variant,String desktop) {
        AlertDialog wait=UiDialogs.builder(activity).setTitle("Selecting "+DesktopCatalog.find(desktop).label).setMessage("Saving this desktop session for VNC…").setCancelable(false).show();
        new Thread(()->{String failure=null;try{DesktopRepository.selectDesktop(activity.getApplicationContext(),variant,desktop);}catch(Exception error){failure=error.getMessage();}String error=failure;activity.runOnUiThread(()->{if(activity.isFinishing()||activity.isDestroyed())return;wait.dismiss();if(error!=null){showError(activity,error);return;}PreferenceManager.getDefaultSharedPreferences(activity).edit().putString(DesktopInstallWorker.choiceKey(variant.id),desktop).putString(DesktopInstallWorker.stateKey(variant.id),DesktopCatalog.find(desktop).label+" ready for VNC").apply();Toast.makeText(activity,DesktopCatalog.find(desktop).label+" selected for VNC.",Toast.LENGTH_LONG).show();});},"select-discovered-desktop").start();
    }
    private static void repairDiscovered(Mainactivity activity,DistroCatalog.Variant variant,String desktop) {
        AlertDialog wait=UiDialogs.builder(activity).setTitle("Installing VNC components").setMessage("Installing only the missing Linux VNC server packages…").setCancelable(false).show();
        new Thread(()->{String failure=null;try{DesktopRepository.repairVnc(activity.getApplicationContext(),variant,desktop);DesktopRepository.selectDesktop(activity.getApplicationContext(),variant,desktop);}catch(Exception error){failure=error.getMessage();}String error=failure;activity.runOnUiThread(()->{if(activity.isFinishing()||activity.isDestroyed())return;wait.dismiss();if(error!=null){showError(activity,error);return;}PreferenceManager.getDefaultSharedPreferences(activity).edit().putString(DesktopInstallWorker.choiceKey(variant.id),desktop).putString(DesktopInstallWorker.stateKey(variant.id),DesktopCatalog.find(desktop).label+" ready for VNC").apply();Toast.makeText(activity,DesktopCatalog.find(desktop).label+" is ready for VNC.",Toast.LENGTH_LONG).show();});},"repair-vnc-components").start();
    }
    private static void preview(Mainactivity activity,DistroCatalog.Variant variant,DesktopCatalog.Desktop desktop) {
        AlertDialog wait=UiDialogs.builder(activity).setTitle("Checking "+desktop.label+" packages").setMessage("Resolving the minimal desktop, TigerVNC and required dependencies…").setNegativeButton("Close",null).show();
        new Thread(()->{
            DesktopPlan plan=null;String failure=null;try{plan=DesktopRepository.plan(activity.getApplicationContext(),variant,desktop.id);}catch(Exception error){failure=error.getMessage();}
            DesktopPlan result=plan;String error=failure;activity.runOnUiThread(()->{
                if(activity.isFinishing()||activity.isDestroyed()||!wait.isShowing())return;wait.dismiss();if(error!=null){showError(activity,error);return;}
                String audioLine="\nAudio: included (extra download "+Formatter.formatFileSize(activity,result.audioDownload)+").";
                WallpaperCatalog.Image wallpaper=WallpaperCatalog.forDistro(variant.catalogId,variant.family);
                String message="Download: "+Formatter.formatFileSize(activity,result.download)+"\n"+(result.packageTotal?"Unpacked packages: ":"Unpacked (additional disk space): ")+Formatter.formatFileSize(activity,Math.max(0,result.unpacked))+audioLine+"\nWallpaper: "+Formatter.formatFileSize(activity,wallpaper.bytes)+" from GitHub (cached after download).\n\nThe plan includes TigerVNC, Kitty, a lightweight browser, the desktop's file manager and only required desktop components. The distro wallpaper downloads from GitHub and is set automatically. Existing packages are reused.";
                TextView text=new TextView(activity);int padding=(int)(22*activity.getResources().getDisplayMetrics().density);text.setPadding(padding,0,padding,padding);text.setText(message);text.setTextIsSelectable(true);android.widget.ScrollView scroll=new android.widget.ScrollView(activity);scroll.addView(text);
                UiDialogs.builder(activity).setTitle(desktop.label+" · confirm sizes").setView(scroll).setPositiveButton("Install",(d,w)->startInstall(activity,variant,desktop,result)).setNegativeButton(android.R.string.cancel,null).show();
            });
        },"desktop-package-preview").start();
    }
    private static void startInstall(Mainactivity activity,DistroCatalog.Variant variant,DesktopCatalog.Desktop desktop,DesktopPlan plan) {
        try {
            DesktopInstallWorker.start(activity.getApplicationContext(),variant,desktop.id,plan);
            showInstallProgress(activity,variant,desktop);
        } catch(Exception error) { showError(activity,error.getMessage()); }
    }
    private static void showInstallProgress(Mainactivity activity,DistroCatalog.Variant variant,DesktopCatalog.Desktop desktop) {
        TextView message=new TextView(activity);int padding=(int)(22*activity.getResources().getDisplayMetrics().density);
        message.setPadding(padding,0,padding,padding);message.setText("Preparing desktop…");
        AlertDialog dialog=UiDialogs.builder(activity).setTitle("Installing "+desktop.label)
                .setView(message).setCancelable(false).setNegativeButton("Cancel installation",(d,w)->{}).create();
        dialog.show();
        android.widget.Button cancelButton=dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        cancelButton.setOnClickListener(view->{
            try {
                DesktopInstallWorker.requestCancel(activity.getApplicationContext(),variant.id);
                message.setText("Cancellation requested. The active package transaction will finish safely.");
                cancelButton.setEnabled(false);
            } catch(Exception error) { showError(activity,error.getMessage()); }
        });
        Handler handler=new Handler(Looper.getMainLooper());
        Runnable update=new Runnable(){
            @Override public void run() {
                if(!dialog.isShowing()||activity.isFinishing()||activity.isDestroyed())return;
                android.content.SharedPreferences preferences=PreferenceManager.getDefaultSharedPreferences(activity);
                message.setText(preferences.getString(DesktopInstallWorker.stateKey(variant.id),"Preparing desktop…"));
                if(DesktopInstallWorker.busy(activity,variant.id)){handler.postDelayed(this,500);return;}
                dialog.dismiss();
                String error=preferences.getString(DesktopInstallWorker.errorKey(variant.id),null);
                if(error!=null)showError(activity,error);
                else Toast.makeText(activity,preferences.getString(DesktopInstallWorker.stateKey(variant.id),"Desktop installation finished."),Toast.LENGTH_LONG).show();
            }
        };
        handler.postDelayed(update,250);
    }
    private static int[] nativeSize(Mainactivity activity){Display display=activity.getWindowManager().getDefaultDisplay();Display.Mode mode=display.getMode();int w=mode.getPhysicalWidth(),h=mode.getPhysicalHeight();if(w<320||h<320){w=activity.getResources().getDisplayMetrics().widthPixels;h=activity.getResources().getDisplayMetrics().heightPixels;}boolean landscape=activity.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;return landscape?new int[]{Math.max(w,h),Math.min(w,h)}:new int[]{Math.min(w,h),Math.max(w,h)};}
    private static void connect(Mainactivity activity,DistroCatalog.Variant variant) {
        if(PreferenceManager.getDefaultSharedPreferences(activity).getString(DesktopInstallWorker.choiceKey(variant.id),null)==null){showError(activity,"Use Install desktop first. It also configures the minimal VNC server.");return;}
        int[] size=nativeSize(activity);AlertDialog wait=UiDialogs.builder(activity).setTitle("Starting VNC").setMessage("Starting the desktop on this phone’s native display size…").setCancelable(false).show();
        new Thread(()->{DesktopRepository.Connection connection=null;String failure=null,password=null;try{VncInstaller.ensureInstalled(activity.getApplicationContext());connection=DesktopRepository.start(activity.getApplicationContext(),variant,size[0],size[1]);password=DesktopSecrets.password(activity.getApplicationContext(),variant.id);}catch(Exception error){failure=error.getMessage();}
            DesktopRepository.Connection result=connection;String error=failure,credential=password;activity.runOnUiThread(()->{if(activity.isFinishing()||activity.isDestroyed())return;wait.dismiss();if(error!=null){showError(activity,error);return;}Intent viewer=new Intent().setComponent(new ComponentName(VncInstaller.PACKAGE,"com.rr.vnc.MainActivity")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("port",result.port).putExtra("audio_port",result.audioPort).putExtra("password",credential).putExtra("title",variant.label);try{activity.startActivity(viewer);}catch(RuntimeException launchError){showError(activity,"The RR VNC viewer could not open. Install the bundled viewer again from Install desktop.");}});
        },"start-local-vnc").start();
    }
    private static void showError(Mainactivity activity,String error) {UiDialogs.builder(activity).setTitle("Desktop / VNC").setMessage(error==null?"The operation failed.":error).setPositiveButton(android.R.string.ok,null).show();}
}
