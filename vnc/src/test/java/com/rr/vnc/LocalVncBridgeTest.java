package com.rr.vnc;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import static org.junit.Assert.*;

public class LocalVncBridgeTest {
    private static String http(String url) throws Exception {
        HttpURLConnection connection=(HttpURLConnection)new URL(url).openConnection();connection.setConnectTimeout(3000);connection.setReadTimeout(3000);
        try(InputStream input=connection.getInputStream()){ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] b=new byte[4096];int n;while((n=input.read(b))!=-1)out.write(b,0,n);return out.toString("UTF-8");}
    }
    @Test public void onlyRandomSessionAssetsAreServedAndCredentialsAreNotInUrl() throws Exception {
        try(LocalVncBridge bridge=new LocalVncBridge(name->new ByteArrayInputStream(name.getBytes(StandardCharsets.US_ASCII)),5910,"samplePwd")){
            assertEquals("vnc.html",http(bridge.url()));assertFalse(bridge.url().contains("samplePwd"));
            String prefix=bridge.url().replace("vnc.html","");
            HttpURLConnection config=(HttpURLConnection)new URL(prefix+"defaults.json").openConnection();
            assertEquals("no-store",config.getHeaderField("Cache-Control"));
            assertTrue(http(prefix+"defaults.json").contains("samplePwd"));
            assertEquals(404,((HttpURLConnection)new URL(bridge.origin()+"/").openConnection()).getResponseCode());
            assertEquals(404,((HttpURLConnection)new URL(prefix+"%2e%2e/secret").openConnection()).getResponseCode());
        }
    }
    private static String handshake(Socket socket,String address,String origin)throws Exception{
        URL url=new URL(address);String request="GET "+url.getPath().replace("vnc.html","rfb")+" HTTP/1.1\r\nHost: 127.0.0.1:"+url.getPort()+"\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nOrigin: "+origin+"\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Protocol: binary\r\n\r\n";
        socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));socket.getOutputStream().flush();
        ByteArrayOutputStream response=new ByteArrayOutputStream();int b;while((b=socket.getInputStream().read())!=-1){response.write(b);if(response.toString("US-ASCII").endsWith("\r\n\r\n"))break;}return response.toString("US-ASCII");
    }
    @Test public void crossOriginWebSocketIsRejectedBeforeOpeningRfb() throws Exception {
        try(ServerSocket rfb=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"));LocalVncBridge bridge=new LocalVncBridge(name->new ByteArrayInputStream(new byte[0]),rfb.getLocalPort(),"");Socket socket=new Socket("127.0.0.1",bridge.port())){
            socket.setSoTimeout(3000);assertTrue(handshake(socket,bridge.url(),"http://untrusted.example").startsWith("HTTP/1.1 403"));
            rfb.setSoTimeout(100);assertThrows(SocketTimeoutException.class,rfb::accept);
        }
    }
    private static void masked(OutputStream out,int opcode,byte[] bytes)throws Exception{
        out.write(128|opcode);int n=bytes.length;
        if(n<126)out.write(128|n);else if(n<=65535){out.write(128|126);out.write(n>>>8);out.write(n);}else{out.write(128|127);for(int i=7;i>=0;i--)out.write((int)(((long)n>>>(8*i))&255));}
        byte[] mask={1,2,3,4};out.write(mask);for(int i=0;i<n;i++)out.write(bytes[i]^mask[i&3]);out.flush();
    }
    private static byte[] frame(InputStream in,int opcode)throws Exception{
        assertEquals(128|opcode,in.read());int n=in.read();assertTrue(n>=0&&n<128);
        long length=n;if(n==126)length=(in.read()<<8)|in.read();else if(n==127){length=0;for(int i=0;i<8;i++)length=(length<<8)|in.read();}
        assertTrue(length<1000000);byte[] bytes=new byte[(int)length];new DataInputStream(in).readFully(bytes);return bytes;
    }
    @Test public void binaryRfbStreamingAndPingPongWorkWithLargeMaskedFrames() throws Exception {
        AtomicBoolean echoed=new AtomicBoolean();
        try(ServerSocket rfb=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"));LocalVncBridge bridge=new LocalVncBridge(name->new ByteArrayInputStream(new byte[0]),rfb.getLocalPort(),"")){
            Thread echo=new Thread(()->{try(Socket client=rfb.accept()){byte[] buffer=new byte[8192];int n;while((n=client.getInputStream().read(buffer))!=-1){client.getOutputStream().write(buffer,0,n);client.getOutputStream().flush();}echoed.set(true);}catch(IOException ignored){}});echo.setDaemon(true);echo.start();
            try(Socket socket=new Socket("127.0.0.1",bridge.port())){
                socket.setSoTimeout(5000);String headers=handshake(socket,bridge.url(),bridge.origin());assertTrue(headers.startsWith("HTTP/1.1 101"));assertTrue(headers.contains("s3pPLMBiTxaQ9kYGzzhZRbK+xOo="));
                masked(socket.getOutputStream(),9,new byte[]{7,8});assertArrayEquals(new byte[]{7,8},frame(socket.getInputStream(),10));
                byte[] data=new byte[130000];for(int i=0;i<data.length;i++)data[i]=(byte)i;
                masked(socket.getOutputStream(),2,data);ByteArrayOutputStream received=new ByteArrayOutputStream();while(received.size()<data.length)received.write(frame(socket.getInputStream(),2));assertArrayEquals(data,received.toByteArray());
                masked(socket.getOutputStream(),8,new byte[0]);assertEquals(0,frame(socket.getInputStream(),8).length);
            }
            echo.join(2000);assertTrue(echoed.get());
        }
    }
}
