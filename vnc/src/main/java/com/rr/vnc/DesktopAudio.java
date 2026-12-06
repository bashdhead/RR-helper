package com.rr.vnc;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Optional authenticated, loopback-only PCM playback. No microphone access. */
final class DesktopAudio {
    interface Status { void changed(boolean playing,String message); }
    private volatile boolean running;
    private volatile Socket socket;
    private volatile AudioTrack track;
    private long generation;
    private AudioManager manager;
    private AudioFocusRequest focus;
    private final AudioManager.OnAudioFocusChangeListener listener=change->{if(change==AudioManager.AUDIOFOCUS_LOSS)stop();};

    synchronized void start(Context context,int port,String token,Status status) {
        stopLocked();
        if(port<1024||port>65535){status.changed(false,"Enable desktop audio in Install desktop first.");return;}
        manager=(AudioManager)context.getSystemService(Context.AUDIO_SERVICE);
        AudioAttributes attributes=new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        int granted;
        if(Build.VERSION.SDK_INT>=26){focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes).setOnAudioFocusChangeListener(listener).build();granted=manager.requestAudioFocus(focus);}
        else granted=manager.requestAudioFocus(listener,AudioManager.STREAM_MUSIC,AudioManager.AUDIOFOCUS_GAIN);
        if(granted!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){releaseFocusLocked();status.changed(false,"Audio focus is unavailable.");return;}
        running=true;final long session=++generation;
        new Thread(()->runSession(session,port,token,attributes,status),"rr-desktop-audio").start();
    }
    private void runSession(long session,int port,String token,AudioAttributes attributes,Status status) {
        Socket owned=new Socket();AudioTrack playback=null;
        try {
            synchronized(this){if(!current(session))return;socket=owned;}
            owned.connect(new InetSocketAddress("127.0.0.1",port),5000);owned.setTcpNoDelay(true);owned.setSoTimeout(5000);
            owned.getOutputStream().write(("RR-AUDIO1 "+token+"\n").getBytes(StandardCharsets.US_ASCII));owned.getOutputStream().flush();
            ByteArrayOutputStream header=new ByteArrayOutputStream();int value;
            while((value=owned.getInputStream().read())!=-1&&value!='\n'){header.write(value);if(header.size()>80)throw new IOException("Invalid audio response");}
            if(!"OK PCM16LE 48000 2".equals(header.toString("US-ASCII")))throw new IOException("Desktop audio authentication failed.");
            int buffer=Math.max(19200,AudioTrack.getMinBufferSize(48000,AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT)*2);
            playback=new AudioTrack.Builder().setAudioAttributes(attributes).setAudioFormat(new AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(buffer).setTransferMode(AudioTrack.MODE_STREAM).build();
            if(playback.getState()!=AudioTrack.STATE_INITIALIZED)throw new IOException("Android audio output could not initialize.");
            synchronized(this){if(!current(session))return;track=playback;}
            owned.setSoTimeout(0);playback.play();status.changed(true,"Desktop audio on");
            byte[] pcm=new byte[7680];int pending=0,count;
            while(current(session)&&(count=owned.getInputStream().read(pcm,pending,pcm.length-pending))!=-1){
                int total=pending+count,complete=total-(total%4),offset=0;
                while(current(session)&&offset<complete){int written=playback.write(pcm,offset,complete-offset);if(written<0)throw new IOException("Android audio output stopped.");if(written==0)continue;offset+=written;}
                pending=total-complete;if(pending>0)System.arraycopy(pcm,complete,pcm,0,pending);
            }
        }catch(Exception error){if(current(session))status.changed(false,error.getMessage()==null?"Desktop audio disconnected.":error.getMessage());}
        finally {
            try{owned.close();}catch(IOException ignored){}
            if(playback!=null){try{playback.stop();}catch(RuntimeException ignored){}playback.release();}
            synchronized(this){if(current(session)){socket=null;track=null;running=false;releaseFocusLocked();status.changed(false,"Desktop audio off");}}
        }
    }
    private synchronized boolean current(long session){return running&&generation==session;}
    synchronized boolean isRunning(){return running;}
    synchronized void stop(){stopLocked();}
    private void stopLocked(){generation++;running=false;Socket active=socket;socket=null;if(active!=null)try{active.close();}catch(IOException ignored){}AudioTrack output=track;track=null;if(output!=null)try{output.pause();output.flush();}catch(RuntimeException ignored){}releaseFocusLocked();}
    private void releaseFocusLocked(){if(manager!=null){if(Build.VERSION.SDK_INT>=26&&focus!=null)manager.abandonAudioFocusRequest(focus);else manager.abandonAudioFocus(listener);}focus=null;manager=null;}
}
