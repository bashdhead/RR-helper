package com.rr.vnc;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/** Asset HTTP server and RFC6455 binary-to-RFB bridge, bound only to loopback. */
public final class LocalVncBridge implements Closeable {
    public interface Assets { InputStream open(String name) throws IOException; }
    private final ServerSocket server;
    private final ExecutorService workers=Executors.newFixedThreadPool(12);
    private final Semaphore permits=new Semaphore(10);
    private final Set<Socket> sockets=Collections.synchronizedSet(new HashSet<>());
    private final Assets assets;
    private final int vncPort;
    private final String token,password;
    private volatile boolean closed;

    public LocalVncBridge(Assets assets,int vncPort,String password) throws IOException {
        if(vncPort<1024||vncPort>65535)throw new IOException("VNC port must be between 1024 and 65535.");
        this.assets=assets;this.vncPort=vncPort;this.password=password==null?"":password;
        byte[] entropy=new byte[24];new SecureRandom().nextBytes(entropy);StringBuilder path=new StringBuilder();
        for(byte b:entropy)path.append(String.format(Locale.ROOT,"%02x",b&255));token=path.toString();
        server=new ServerSocket();server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),12);
        Thread accept=new Thread(()->{
            while(!closed)try{
                Socket socket=server.accept();
                if(!permits.tryAcquire()){socket.close();continue;}
                sockets.add(socket);workers.execute(()->{try{serve(socket);}catch(Exception ignored){}finally{sockets.remove(socket);try{socket.close();}catch(IOException ignored){}permits.release();}});
            }catch(IOException ignored){if(closed)break;}
        },"rr-vnc-http");accept.setDaemon(true);accept.start();
    }
    public int port(){return server.getLocalPort();}
    public String origin(){return "http://127.0.0.1:"+port();}
    public String url(){return origin()+"/"+token+"/vnc.html";}
    private void serve(Socket socket) throws Exception {
        socket.setSoTimeout(15000);socket.setTcpNoDelay(true);
        InputStream input=socket.getInputStream();OutputStream output=socket.getOutputStream();
        String request=line(input);String[] parts=request.split(" ");
        if(parts.length!=3||!parts[0].equals("GET")){respond(output,405,"text/plain",new byte[0]);return;}
        Map<String,String> headers=new HashMap<>();int count=request.length();
        for(String header;(header=line(input)).length()>0;){count+=header.length();if(count>32768)throw new IOException("Headers too large");int colon=header.indexOf(':');if(colon>0)headers.put(header.substring(0,colon).trim().toLowerCase(Locale.ROOT),header.substring(colon+1).trim());}
        if(!("127.0.0.1:"+port()).equals(headers.get("host"))){respond(output,403,"text/plain",new byte[0]);return;}
        String raw=parts[1].split("\\?",2)[0];String path=URLDecoder.decode(raw,"UTF-8");String prefix="/"+token+"/";
        if(!path.startsWith(prefix)){respond(output,404,"text/plain",new byte[0]);return;}
        String name=path.substring(prefix.length());
        if(name.equals("rfb")){
            if(!origin().equals(headers.get("origin"))||!"websocket".equalsIgnoreCase(headers.get("upgrade"))||!"13".equals(headers.get("sec-websocket-version"))){respond(output,403,"text/plain",new byte[0]);return;}
            String key=headers.get("sec-websocket-key");if(key==null||!key.matches("[A-Za-z0-9+/]{22}=="))throw new IOException("Invalid WebSocket key");
            Socket target=new Socket();sockets.add(target);
            try{
                target.connect(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),vncPort),5000);target.setTcpNoDelay(true);
                String accept=base64(MessageDigest.getInstance("SHA-1").digest((key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
                String protocol=headers.get("sec-websocket-protocol");
                String response="HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: "+accept+"\r\n";
                if(protocol!=null&&java.util.Arrays.asList(protocol.split(",\\s*")).contains("binary"))response+="Sec-WebSocket-Protocol: binary\r\n";
                output.write((response+"\r\n").getBytes(StandardCharsets.US_ASCII));output.flush();socket.setSoTimeout(0);
                Thread receiver=new Thread(()->{try{byte[] bytes=new byte[65536];int n;while((n=target.getInputStream().read(bytes))!=-1)frame(output,2,bytes,n);}catch(IOException ignored){}finally{try{socket.close();}catch(IOException ignored){}}},"rr-vnc-rfb");
                receiver.setDaemon(true);receiver.start();
                receiveFrames(input,output,target.getOutputStream());
            }finally{sockets.remove(target);target.close();}
            return;
        }
        if(name.equals("defaults.json")||name.equals("mandatory.json")){
            String settings="{\"host\":\"127.0.0.1\",\"port\":"+port()+",\"path\":\""+token+"/rfb\",\"encrypt\":false,\"autoconnect\":true,\"resize\":\"remote\",\"compression\":2,\"quality\":9,\"reconnect\":false,\"logging\":\"error\",\"password\":"+json(password)+"}";
            respond(output,200,"application/json",settings.getBytes(StandardCharsets.UTF_8));return;
        }
        if(name.isEmpty()||name.contains("..")||!name.matches("[A-Za-z0-9_./-]+")){respond(output,404,"text/plain",new byte[0]);return;}
        try(InputStream file=assets.open(name)){
            ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] bytes=new byte[8192];int n;
            while((n=file.read(bytes))!=-1){data.write(bytes,0,n);if(data.size()>4*1024*1024)throw new IOException("Asset too large");}
            respond(output,200,mime(name),data.toByteArray());
        }catch(IOException missing){respond(output,404,"text/plain",new byte[0]);}
    }
    static String json(String value){StringBuilder out=new StringBuilder("\"");for(int i=0;i<value.length();i++){char c=value.charAt(i);if(c=='"'||c=='\\')out.append('\\').append(c);else if(c<32)out.append(String.format(Locale.ROOT,"\\u%04x",(int)c));else out.append(c);}return out.append('"').toString();}
    static String base64(byte[] bytes){String alphabet="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";StringBuilder out=new StringBuilder();for(int i=0;i<bytes.length;i+=3){int n=(bytes[i]&255)<<16;if(i+1<bytes.length)n|=(bytes[i+1]&255)<<8;if(i+2<bytes.length)n|=bytes[i+2]&255;out.append(alphabet.charAt((n>>>18)&63)).append(alphabet.charAt((n>>>12)&63)).append(i+1<bytes.length?alphabet.charAt((n>>>6)&63):'=').append(i+2<bytes.length?alphabet.charAt(n&63):'=');}return out.toString();}
    private static String mime(String name){if(name.endsWith(".js"))return "application/javascript";if(name.endsWith(".css"))return "text/css";if(name.endsWith(".html"))return "text/html";if(name.endsWith(".svg"))return "image/svg+xml";if(name.endsWith(".png"))return "image/png";if(name.endsWith(".ico"))return "image/x-icon";if(name.endsWith(".json"))return "application/json";if(name.endsWith(".woff2"))return "font/woff2";return "application/octet-stream";}
    private void respond(OutputStream output,int status,String type,byte[] bytes)throws IOException{
        String headers="HTTP/1.1 "+status+" "+(status==200?"OK":"Unavailable")+"\r\nConnection: close\r\nContent-Type: "+type+"\r\nContent-Length: "+bytes.length+"\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'self' data: blob:; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; connect-src 'self' ws://127.0.0.1:"+port()+"; frame-ancestors 'none'; object-src 'none'\r\n\r\n";
        output.write(headers.getBytes(StandardCharsets.US_ASCII));output.write(bytes);output.flush();
    }
    private static String line(InputStream input)throws IOException{ByteArrayOutputStream line=new ByteArrayOutputStream();for(int b;(b=input.read())!=-1;){if(b=='\n')return new String(line.toByteArray(),StandardCharsets.US_ASCII).replace("\r","");line.write(b);if(line.size()>8192)throw new IOException("Line too long");}throw new EOFException();}
    private static int read(InputStream input)throws IOException{int b=input.read();if(b<0)throw new EOFException();return b;}
    private static void fully(InputStream input,byte[] bytes,int n)throws IOException{int offset=0;while(offset<n){int count=input.read(bytes,offset,n-offset);if(count<0)throw new EOFException();offset+=count;}}
    private static void receiveFrames(InputStream input,OutputStream output,OutputStream target)throws IOException{
        boolean fragmented=false;
        while(true){
            int first=read(input),second=read(input);boolean fin=(first&128)!=0;int opcode=first&15;
            if((first&112)!=0||(second&128)==0)throw new IOException("Invalid WebSocket frame");
            long length=second&127;
            if(length==126)length=(read(input)<<8)|read(input);else if(length==127){length=0;for(int i=0;i<8;i++){int value=read(input);if(i==0&&(value&128)!=0)throw new IOException("Invalid frame length");length=(length<<8)|value;}}
            if(length>64L*1024*1024)throw new IOException("WebSocket frame too large");
            byte[] mask=new byte[4];fully(input,mask,4);
            if(opcode>=8){if(!fin||length>125)throw new IOException("Invalid control frame");byte[] data=new byte[(int)length];fully(input,data,data.length);for(int i=0;i<data.length;i++)data[i]^=mask[i&3];if(opcode==8){frame(output,8,data,data.length);return;}if(opcode==9)frame(output,10,data,data.length);else if(opcode!=10)throw new IOException("Unknown control frame");continue;}
            if(opcode==2){if(fragmented)throw new IOException("Invalid fragmentation");fragmented=!fin;}else if(opcode==0){if(!fragmented)throw new IOException("Unexpected continuation");fragmented=!fin;}else throw new IOException("Binary frames required");
            byte[] buffer=new byte[16384];long offset=0;while(offset<length){int count=(int)Math.min(buffer.length,length-offset);fully(input,buffer,count);for(int i=0;i<count;i++)buffer[i]^=mask[(int)((offset+i)&3)];target.write(buffer,0,count);offset+=count;}target.flush();
        }
    }
    private static void frame(OutputStream output,int opcode,byte[] bytes,int length)throws IOException{synchronized(output){output.write(128|opcode);if(length<126)output.write(length);else if(length<=65535){output.write(126);output.write(length>>>8);output.write(length);}else{output.write(127);for(int i=7;i>=0;i--)output.write((int)(((long)length>>>(8*i))&255));}output.write(bytes,0,length);output.flush();}}
    @Override public void close()throws IOException{closed=true;server.close();synchronized(sockets){for(Socket socket:sockets)try{socket.close();}catch(IOException ignored){}}workers.shutdownNow();}
}
