package com.rr.vnc;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayInputStream;

public final class MainActivity extends Activity {
    private FrameLayout root;
    private WebView web;
    private ImageButton rotationButton;
    private View menuControls,arrowControls;
    private LocalVncBridge bridge;
    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;
    private final DesktopAudio audio = new DesktopAudio();
    private int connectionPort=-1, audioPort;
    private String password="", desktopTitle="Local Linux desktop";
    private volatile int nativeWidth=1080,nativeHeight=2400;
    private volatile boolean touchpad=true;
    private boolean fullscreen=true,recovering,audioEnabled=true,vncConnected;
    private int orientationMode;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if(Build.VERSION.SDK_INT>=28)getWindow().getAttributes().layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        root=new FrameLayout(this);root.setBackgroundColor(Color.rgb(15,24,38));setContentView(root);
        if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener((view,insets)->{fitControls(insets);return insets;});
        touchpad=getPreferences(MODE_PRIVATE).getBoolean("touchpad",true);
        orientationMode=getPreferences(MODE_PRIVATE).getInt("orientation",0);applyOrientation();
        readIntent(getIntent());
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);readIntent(intent);}
    private void readIntent(Intent intent) {
        int port=intent.getIntExtra("port",-1);
        if(port>=1024&&port<=65535){connectionPort=port;password=intent.getStringExtra("password");if(password==null)password="";audioPort=intent.getIntExtra("audio_port",0);audioEnabled=true;desktopTitle=intent.getStringExtra("title");if(desktopTitle==null)desktopTitle="Linux desktop";intent.removeExtra("password");openViewer();}
        else if(connectionPort<1024||web==null)setup();
    }
    private int dp(int value){return (int)(value*getResources().getDisplayMetrics().density+.5f);}
    private Button button(String text){Button button=new Button(this);button.setText(text);button.setAllCaps(false);return button;}
    private void setup() {
        releaseViewer();connectionPort=-1;password="";audioPort=0;root.removeAllViews();applyFullscreen(false);
        LinearLayout form=new LinearLayout(this);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(20),dp(28),dp(20),dp(20));root.addView(form,new FrameLayout.LayoutParams(-1,-1));
        TextView title=new TextView(this);title.setText("RR VNC\nNative-resolution desktop viewer");title.setTextColor(Color.WHITE);title.setTextSize(22);form.addView(title);
        EditText port=new EditText(this);port.setHint("Local VNC port");port.setText("5910");port.setTextColor(Color.WHITE);port.setInputType(InputType.TYPE_CLASS_NUMBER);form.addView(port);
        EditText credential=new EditText(this);credential.setHint("VNC password");credential.setTextColor(Color.WHITE);credential.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);form.addView(credential);
        Button connect=button("Connect to 127.0.0.1");form.addView(connect);
        connect.setOnClickListener(view->{try{int selected=Integer.parseInt(port.getText().toString());if(selected<1024||selected>65535)throw new NumberFormatException();connectionPort=selected;password=credential.getText().toString();credential.setText("");desktopTitle="Local Linux desktop";audioPort=0;audioEnabled=true;openViewer();}catch(NumberFormatException error){port.setError("Use a port from 1024 to 65535");}});
        Button about=button("About / open-source licenses");form.addView(about);about.setOnClickListener(view->about());
    }
    @SuppressLint({"SetJavaScriptEnabled","AddJavascriptInterface"})
    private void openViewer() {
        releaseViewer();root.removeAllViews();recovering=false;fullscreen=true;updateViewport();
        try {
            bridge=new LocalVncBridge(name->getAssets().open("novnc/"+name),connectionPort,password);
            WebView next=new WebView(this);web=next;WebView.setWebContentsDebuggingEnabled(false);
            WebSettings settings=next.getSettings();settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(true);settings.setAllowFileAccess(false);settings.setAllowContentAccess(false);settings.setCacheMode(WebSettings.LOAD_NO_CACHE);settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);settings.setMediaPlaybackRequiresUserGesture(true);
            CookieManager.getInstance().setAcceptCookie(false);CookieManager.getInstance().setAcceptThirdPartyCookies(next,false);
            next.setBackgroundColor(Color.BLACK);next.addJavascriptInterface(new NativeControls(),"RRNativeBridge");
            next.setWebChromeClient(new WebChromeClient(){
                @Override public void onShowCustomView(View view,CustomViewCallback callback){if(customView!=null){callback.onCustomViewHidden();return;}customView=view;customCallback=callback;root.addView(view,new FrameLayout.LayoutParams(-1,-1));fullscreen=true;applyFullscreen(true);}
                @Override public void onHideCustomView(){hideCustomView();}
            });
            next.setWebViewClient(new WebViewClient(){
                private boolean local(Uri uri){return bridge!=null&&"http".equals(uri.getScheme())&&"127.0.0.1".equals(uri.getHost())&&uri.getPort()==bridge.port();}
                @Override public boolean shouldOverrideUrlLoading(WebView view,WebResourceRequest request){return !local(request.getUrl());}
                @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest request){if(!local(request.getUrl()))return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));return null;}
                @Override public void onPageFinished(WebView view,String url){view.clearHistory();updateViewport();}
                @Override public boolean onRenderProcessGone(WebView view,RenderProcessGoneDetail detail){if(web==view)web=null;root.removeView(view);try{view.destroy();}catch(RuntimeException ignored){}showRecovery("The viewer renderer stopped. Reconnect to continue the same desktop.");return true;}
                @Override public void onReceivedError(WebView view,WebResourceRequest request,android.webkit.WebResourceError error){if(request.isForMainFrame()&&web==view)showRecovery("The viewer page could not load. You can reconnect without restarting the app.");}
            });
            root.addView(next,new FrameLayout.LayoutParams(-1,-1));
            addViewerControls();
            applyFullscreen(true);next.loadUrl(bridge.url());
        }catch(Exception error){showRecovery("Could not open the local viewer: "+error.getMessage());}
    }
    private void addViewerControls(){
        LinearLayout menu=new LinearLayout(this);menu.setOrientation(LinearLayout.VERTICAL);
        rotationButton=new ImageButton(this);rotationButton.setImageResource(R.drawable.ic_rotate);rotationButton.setBackgroundColor(0xc0203040);rotationButton.setPadding(dp(12),dp(10),dp(12),dp(10));
        menu.addView(rotationButton,new LinearLayout.LayoutParams(dp(50),dp(48)));rotationButton.setOnClickListener(view->toggleOrientation());updateRotationButton();
        Button controls=button("☰");controls.setTextSize(23);controls.setTextColor(Color.WHITE);controls.setBackgroundColor(0xc0203040);controls.setContentDescription("VNC controls");
        LinearLayout.LayoutParams buttonParams=new LinearLayout.LayoutParams(dp(50),dp(48));buttonParams.topMargin=dp(8);menu.addView(controls,buttonParams);controls.setOnClickListener(view->controls());
        FrameLayout.LayoutParams menuParams=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.RIGHT);menuParams.rightMargin=dp(12);menuParams.bottomMargin=dp(12);root.addView(menu,menuParams);menuControls=menu;
        GridLayout keys=new GridLayout(this);keys.setColumnCount(3);keys.setRowCount(2);keys.setAlignmentMode(GridLayout.ALIGN_BOUNDS);
        addKeyButton(keys,"↑",1,0,"up");addKeyButton(keys,"←",0,1,"left");addKeyButton(keys,"↓",1,1,"down");addKeyButton(keys,"→",2,1,"right");
        ImageButton keyboard=new ImageButton(this);keyboard.setImageResource(R.drawable.ic_keyboard);keyboard.setContentDescription("Show desktop keyboard");keyboard.setBackgroundColor(0xc0203040);keyboard.setPadding(dp(10),dp(10),dp(10),dp(10));
        GridLayout.LayoutParams keyboardParams=new GridLayout.LayoutParams(GridLayout.spec(0),GridLayout.spec(0));keyboardParams.width=dp(48);keyboardParams.height=dp(48);keyboardParams.setMargins(dp(2),dp(2),dp(2),dp(2));keys.addView(keyboard,keyboardParams);keyboard.setOnClickListener(view->script("window.rrKeyboard&&window.rrKeyboard()"));
        FrameLayout.LayoutParams keysParams=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.LEFT);keysParams.leftMargin=dp(12);keysParams.bottomMargin=dp(12);root.addView(keys,keysParams);arrowControls=keys;
        if(Build.VERSION.SDK_INT>=30&&root.getRootWindowInsets()!=null)fitControls(root.getRootWindowInsets());root.requestApplyInsets();
    }
    private void fitControls(WindowInsets insets){
        if(Build.VERSION.SDK_INT<30)return;
        int bottom=dp(12)+insets.getInsets(WindowInsets.Type.ime()).bottom;
        for(View controls:new View[]{menuControls,arrowControls})if(controls!=null){FrameLayout.LayoutParams params=(FrameLayout.LayoutParams)controls.getLayoutParams();if(params.bottomMargin!=bottom){params.bottomMargin=bottom;controls.setLayoutParams(params);}}
    }
    private void controls() {
        String[] labels={"Keyboard",touchpad?"Touch mode: touchpad":"Touch mode: direct touch","Right click",fullscreen?"Exit fullscreen":"Fullscreen",audio.isRunning()?"Desktop audio: on":"Desktop audio: off","Reconnect","Dismiss error message","Disconnect","About","Screen orientation: "+orientationLabel(),"Keyboard shortcuts: Ctrl+C / V / X","Return to RR Helper"};
        new AlertDialog.Builder(this).setTitle(desktopTitle+"\n"+nativeWidth+" × "+nativeHeight+" · lossless").setItems(labels,(dialog,index)->{
            switch(index){
                case 0:script("window.rrKeyboard&&window.rrKeyboard()");break;
                case 1:touchpad=!touchpad;getPreferences(MODE_PRIVATE).edit().putBoolean("touchpad",touchpad).apply();script("window.rrTouchpad&&window.rrTouchpad("+touchpad+")");Toast.makeText(this,touchpad?"Tap: click · two fingers: right-click / scroll · hold: drag":"Direct touch enabled",Toast.LENGTH_LONG).show();break;
                case 2:script("window.rrClick&&window.rrClick(4)");break;
                case 3:fullscreen=!fullscreen;applyFullscreen(fullscreen);break;
                case 4:toggleAudio();break;
                case 5:openViewer();break;
                case 6:script("window.rrDismissError&&window.rrDismissError()");break;
                case 7:setup();break;
                case 8:about();break;
                case 9:chooseOrientation();break;
                case 10:keyboardShortcuts();break;
                case 11:returnToHelper();break;
                default:break;
            }
        }).setNegativeButton("Close",null).show();
    }
    private String orientationLabel(){return orientationMode==1?"Portrait":orientationMode==2?"Landscape":"Auto";}
    private void toggleOrientation(){
        orientationMode=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE?1:2;
        getPreferences(MODE_PRIVATE).edit().putInt("orientation",orientationMode).apply();applyOrientation();updateRotationButton();
    }
    private void updateRotationButton(){if(rotationButton!=null)rotationButton.setContentDescription(getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE?"Switch to portrait":"Switch to landscape");}
    private void applyOrientation(){setRequestedOrientation(orientationMode==1?ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:orientationMode==2?ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE:ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);}
    private void chooseOrientation(){
        String[] choices={"Auto","Portrait","Landscape"};
        new AlertDialog.Builder(this).setTitle("Screen orientation").setSingleChoiceItems(choices,orientationMode,(dialog,which)->{
            orientationMode=which;getPreferences(MODE_PRIVATE).edit().putInt("orientation",which).apply();applyOrientation();dialog.dismiss();
        }).setNegativeButton("Cancel",null).show();
    }
    private void keyboardShortcuts(){
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(12),dp(8),dp(12),dp(8));
        TextView note=new TextView(this);note.setText("Send keyboard commands to the Linux desktop");panel.addView(note);
        LinearLayout shortcuts=new LinearLayout(this);shortcuts.setOrientation(LinearLayout.HORIZONTAL);
        addShortcutButton(shortcuts,"Ctrl+C","c");addShortcutButton(shortcuts,"Ctrl+V","v");addShortcutButton(shortcuts,"Ctrl+X","x");panel.addView(shortcuts);
        new AlertDialog.Builder(this).setTitle("Keyboard shortcuts").setView(panel).setNegativeButton("Done",null).show();
    }
    private void addKeyButton(GridLayout grid,String label,int column,int row,String direction){
        Button key=button(label);key.setTextSize(23);key.setTextColor(Color.WHITE);key.setPadding(0,0,0,0);key.setBackgroundColor(0xc0203040);key.setContentDescription("Arrow "+direction);GridLayout.LayoutParams params=new GridLayout.LayoutParams(GridLayout.spec(row),GridLayout.spec(column));params.width=dp(48);params.height=dp(48);params.setMargins(dp(2),dp(2),dp(2),dp(2));grid.addView(key,params);key.setOnClickListener(view->script("window.rrArrow&&window.rrArrow('"+direction+"')"));
    }
    private void addShortcutButton(LinearLayout row,String label,String key){
        Button button=button(label);row.addView(button,new LinearLayout.LayoutParams(0,-2,1));button.setOnClickListener(view->script("window.rrShortcut&&window.rrShortcut('"+key+"')"));
    }
    private void returnToHelper(){
        Intent launch=getPackageManager().getLaunchIntentForPackage("com.rr.helper");
        if(launch==null){Toast.makeText(this,"RR Helper is not installed.",Toast.LENGTH_LONG).show();return;}
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);startActivity(launch);
    }
    private void toggleAudio(){
        if(audio.isRunning()){audioEnabled=false;audio.stop();return;}
        audioEnabled=true;startAudio();
    }
    private void startAudio(){
        if(!vncConnected||audio.isRunning())return;
        audio.start(this,audioPort,password,(playing,message)->runOnUiThread(()->{if(!isFinishing()&&!isDestroyed()&&!"Desktop audio off".equals(message))Toast.makeText(this,message,Toast.LENGTH_LONG).show();}));
    }
    private void script(String source){WebView active=web;if(active!=null)try{active.evaluateJavascript(source,null);}catch(RuntimeException ignored){}}
    private void updateViewport(){
        Display display=getWindowManager().getDefaultDisplay();Display.Mode mode=display.getMode();boolean landscape=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
        int[] size=NativeViewport.resolve(mode.getPhysicalWidth(),mode.getPhysicalHeight(),landscape);nativeWidth=size[0];nativeHeight=size[1];
        script("window.rrNativeViewport&&window.rrNativeViewport("+nativeWidth+","+nativeHeight+")");
    }
    private void applyFullscreen(boolean enabled){
        if(Build.VERSION.SDK_INT>=30){getWindow().setDecorFitsSystemWindows(!enabled);WindowInsetsController controller=getWindow().getInsetsController();if(controller!=null){int bars=WindowInsets.Type.statusBars()|WindowInsets.Type.navigationBars();if(enabled){controller.hide(bars);controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);}else controller.show(bars);}}
        else getWindow().getDecorView().setSystemUiVisibility(enabled?View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION:View.SYSTEM_UI_FLAG_VISIBLE);
    }
    private void hideCustomView(){if(customView!=null){root.removeView(customView);customView=null;}if(customCallback!=null){customCallback.onCustomViewHidden();customCallback=null;}applyFullscreen(fullscreen);}
    private void showRecovery(String message){if(isFinishing()||isDestroyed()||recovering)return;recovering=true;new AlertDialog.Builder(this).setTitle("VNC connection").setMessage(message).setPositiveButton("Reconnect",(dialog,which)->{recovering=false;openViewer();}).setNegativeButton("Disconnect",(dialog,which)->{recovering=false;setup();}).setNeutralButton("Dismiss",(dialog,which)->recovering=false).setOnCancelListener(dialog->recovering=false).show();}
    private void releaseViewer(){
        vncConnected=false;audio.stop();hideCustomView();rotationButton=null;menuControls=null;arrowControls=null;WebView old=web;web=null;
        if(old!=null){if(old.getParent() instanceof ViewGroup)((ViewGroup)old.getParent()).removeView(old);try{old.stopLoading();old.removeJavascriptInterface("RRNativeBridge");old.destroy();}catch(RuntimeException ignored){}}
        if(bridge!=null){try{bridge.close();}catch(Exception ignored){}bridge=null;}
    }
    private void about(){new AlertDialog.Builder(this).setTitle("RR VNC 1.1.3").setMessage("Native display resolution, one-tap portrait/landscape rotation, on-screen arrow keys and keyboard, touchpad gestures and desktop audio, enabled automatically on connection. RR VNC is installed as a separate app and can stay open while you return to RR Helper.\n\nBased on noVNC 1.7.0 (MPL 2.0), with RR Android integration. The bundled JavaScript includes the modified source and license notices.").setPositiveButton("OK",null).setNeutralButton("License texts",(dialog,which)->licenses()).show();}
    private void licenses(){try(java.io.InputStream input=getAssets().open("novnc/LICENSE.txt")){java.io.ByteArrayOutputStream output=new java.io.ByteArrayOutputStream();byte[] bytes=new byte[8192];int n;while((n=input.read(bytes))!=-1)output.write(bytes,0,n);TextView text=new TextView(this);text.setText(new String(output.toByteArray(),java.nio.charset.StandardCharsets.UTF_8));text.setPadding(20,10,20,10);android.widget.ScrollView scroll=new android.widget.ScrollView(this);scroll.addView(text);new AlertDialog.Builder(this).setTitle("noVNC and bundled licenses").setView(scroll).setPositiveButton("OK",null).show();}catch(Exception ignored){}}
    public final class NativeControls {
        @JavascriptInterface public int nativeWidth(){return nativeWidth;}
        @JavascriptInterface public int nativeHeight(){return nativeHeight;}
        @JavascriptInterface public boolean touchpadEnabled(){return touchpad;}
        @JavascriptInterface public void toggleFullscreen(){runOnUiThread(()->{fullscreen=!fullscreen;applyFullscreen(fullscreen);});}
        @JavascriptInterface public void reconnect(){runOnUiThread(()->openViewer());}
        @JavascriptInterface public void connected(){runOnUiThread(()->{vncConnected=true;updateViewport();if(audioEnabled&&audioPort>=1024&&audioPort<=65535)startAudio();});}
        @JavascriptInterface public void disconnected(){runOnUiThread(()->{vncConnected=false;audio.stop();});}
    }
    @Override public void onConfigurationChanged(Configuration configuration){super.onConfigurationChanged(configuration);updateViewport();updateRotationButton();applyFullscreen(fullscreen);}
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus&&connectionPort>=1024)applyFullscreen(fullscreen);}
    @Override protected void onPause(){super.onPause();}
    @Override public void onBackPressed(){if(customView!=null)hideCustomView();else if(connectionPort>=1024)controls();else super.onBackPressed();}
    @Override protected void onDestroy(){releaseViewer();password="";WebStorage.getInstance().deleteAllData();super.onDestroy();}
}
