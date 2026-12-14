package local.list.archiver;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.*;

public final class Usb extends ContentProvider {
    static volatile Usb live;
    static volatile Batch batch;
    final ArrayBlockingQueue<String> q=new ArrayBlockingQueue<>(40);
    static final String END="END";
    volatile boolean done;
    private int nextImage;
    String image(byte[] bytes)throws IOException{
        String key=String.format(Locale.ROOT,"%04d.jpg",++nextImage);
        enqueue(key,bytes);
        return key;
    }
    private void enqueue(String name,byte[] bytes)throws IOException{
        if(this!=live||done||!q.offer(name+" "+Base64.encodeToString(bytes,Base64.NO_WRAP)))throw new IOException("disconnected");
    }
    public boolean onCreate(){return true;}
    public String getType(Uri u){return "application/octet-stream";}
    public Cursor query(Uri u,String[] p,String s,String[] a,String o){return null;}
    public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    static void send(String name,byte[] bytes)throws IOException{
        Usb u=live;
        if(u==null)throw new IOException("disconnected");
        u.enqueue(name,bytes);
    }
    static void note(String s){
        try{send("info",s.getBytes(StandardCharsets.UTF_8));}catch(Exception e){}
    }
    static void finish(String why){
        Usb u=live;if(u==null||u.done)return;
        note(why);u.done=true;u.q.offer(END);
    }
    public synchronized ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(Binder.getCallingUid()!=2000||!"r".equals(mode)||!uri.getPath().matches("/collect/[1-9][0-9]{0,5}"))throw new SecurityException();
        if(live!=null)throw new FileNotFoundException("busy");
        try{
            ParcelFileDescriptor[] pipe=ParcelFileDescriptor.createPipe();
            String id=uri.getLastPathSegment();
            Usb task=new Usb();
            live=task;batch=new Batch(id,0);
            Handler h=new Handler(Looper.getMainLooper());
            new Thread(()->{
                try(OutputStream os=new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])){
                    while(!task.done || !task.q.isEmpty()){
                        String line=task.q.poll(25,TimeUnit.SECONDS);
                        if(line==null||END.equals(line))break;
                        os.write((line+"\n").getBytes(StandardCharsets.US_ASCII));os.flush();
                    }
                }catch(Exception ignored){}
                finally{h.post(()->{
                    if(live==task){
                        Reader r=Reader.active;
                        if(r!=null){r.pause("USB 已结束");r.hide();r.armed=false;r.data=null;}
                        live=null;batch=null;
                    }
                });}
            },"USB-pipe").start();
            h.post(()->{
                Reader r=Reader.active;
                if(r==null){finish("服务未连接");return;}
                try{
                    if(r.packages.isEmpty() || r.heading().isEmpty() || !Main.ready.compareAndSet(true,false)){
                        finish("请先在手机上配置并允许本次接收");return;
                    }
                    r.data=batch;r.mode=r.pref.getInt("mode",0);r.speed=0;r.armed=true;r.message="USB 开始";
                    r.h.removeCallbacks(r.guard);r.h.post(r.guard);
                    h.postDelayed(()->{
                        if(live!=task)return;
                        if(!r.attached){finish("目标应用窗口未在前台或有遮挡");return;}
                        r.start();
                        if(!r.running)finish("无法开始");
                    },850);
                }catch(Exception e){finish("启动异常");}
            });
            return pipe[0];
        }catch(IOException e){throw new FileNotFoundException("pipe");}
    }
}
