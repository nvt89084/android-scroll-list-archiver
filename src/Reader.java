package local.list.archiver;

import android.accessibilityservice.*;
import android.app.KeyguardManager;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import android.widget.*;
import java.util.*;
import java.time.Instant;

public final class Reader extends AccessibilityService {
    static Reader active;
    static final String PREF="config";
    final Handler h=new Handler(Looper.getMainLooper());
    final Random random=new Random();
    final HashSet<String> packages=new HashSet<>();
    WindowManager wm; LinearLayout bar; TextView label; Button modeButton,speedButton;
    WindowManager.LayoutParams params;
    Batch data; Batch.Bottom bottom;
    int mode,speed,generation,window=-1,steps,extra,empty;
    long lastScan,started;
    boolean capturing;
    boolean running,armed,attached,gesture,afterMove,scrollEvent,loadWait,registered;
    String message="待开始",sessionPkg;
    SharedPreferences pref;
    final BroadcastReceiver off=new BroadcastReceiver(){
        public void onReceive(Context c,Intent i){pause("屏幕关闭");hide();}
    };
    @Override protected void onServiceConnected(){
        super.onServiceConnected();
        wm=getSystemService(WindowManager.class);pref=getSharedPreferences(PREF,0);
        configure();
        if(!registered){registerReceiver(off,new IntentFilter(Intent.ACTION_SCREEN_OFF));registered=true;}

        active=this;armed=false;
    }
    Set<String> exclusions=Collections.emptySet();
    void configure(){
        exclusions=Batch.exclusions(pref.getString("exclude",""));
        packages.clear();
        String name=pref.getString("package","");
        AccessibilityServiceInfo info=getServiceInfo();
        info.packageNames=new String[]{name.isEmpty()?getPackageName():name};
        setServiceInfo(info);
        if(!name.isEmpty())packages.add(name);
    }
    String heading(){return pref.getString("heading","");}
    @Override public void onAccessibilityEvent(AccessibilityEvent event){
        if(!armed||!packages.contains(Screen.str(event.getPackageName())))return;
        int type=event.getEventType();
        if(type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED){
            if(running && event.getWindowId()!=window){pause("窗口已切换");return;}
            h.removeCallbacks(guard);h.post(guard);
        }
        if(!running)return;
        if(type==AccessibilityEvent.TYPE_VIEW_SCROLLED)scrollEvent=true;
        if(mode==2 && !loadWait && SystemClock.uptimeMillis()-lastScan<1100){
            schedule(240);
        }
    }
    boolean unlocked(){
        return getSystemService(PowerManager.class).isInteractive()&&!getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
    AccessibilityNodeInfo root(){
        if(!unlocked())return null;
        AccessibilityNodeInfo n=getRootInActiveWindow();
        if(n!=null&&!packages.contains(Screen.str(n.getPackageName()))){n.recycle();return null;}
        return n;
    }
    boolean clear(AccessibilityNodeInfo n){
        if(n==null||n.isPassword()||n.isEditable())return false;
        if(running&&(n.getWindowId()!=window||!sessionPkg.equals(Screen.str(n.getPackageName()))))return false;
        Rect bounds=new Rect();n.getBoundsInScreen(bounds);
        int w=getResources().getDisplayMetrics().widthPixels, height=getResources().getDisplayMetrics().heightPixels;
        if(bounds.width()<w*.85||bounds.height()<height*.70||w>=height)return false;
        List<AccessibilityWindowInfo> wins=getWindows();
        boolean found=false;
        for(AccessibilityWindowInfo x:wins){
            if(x.getId()==n.getWindowId()){
                if(x.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION || !x.isActive())return false;
                found=true;continue;
            }
            if(x.getType()==AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY&&
                ("列表归档控制".equals(Screen.str(x.getTitle()))||isOwnBar(x)))continue;
            Rect r=new Rect();x.getBoundsInScreen(r);
            if(!found&&Rect.intersects(r,new Rect(0,height/10,w,height*9/10)))return false;
        }
        return found;
    }
    boolean isOwnBar(AccessibilityWindowInfo x){
        if(!attached||bar==null)return false;
        int[] pos=new int[2];bar.getLocationOnScreen(pos);Rect r=new Rect();x.getBoundsInScreen(r);
        return Math.abs(pos[0]-r.left)<6&&Math.abs(pos[1]-r.top)<6&&Math.abs(r.height()-bar.getHeight())<8&&Math.abs(r.width()-bar.getWidth())<8;
    }
    final Runnable guard=new Runnable(){
        public void run(){
            if(!armed)return;
            AccessibilityNodeInfo n=null;
            try{
                n=root();
                if(n==null){pause("已离开目标应用");hide();}
                else if(!clear(n)){pause("窗口遮挡或非竖屏");hide();}
                else show();
                if(running&&SystemClock.elapsedRealtime()-started>7200000L)pause("单次已达两小时");
            }catch(RuntimeException e){pause("窗口检查失败");hide();}
            finally{if(n!=null)n.recycle();if(armed)h.postDelayed(this,running?300:750);}
        }
    };
    void start(){
        if(!armed||data==null||running||Usb.live==null||Usb.live.done)return;
        AccessibilityNodeInfo n=null;
        try{
            n=root();
            if(!clear(n)){notifyUser("请在目标应用列表竖屏无遮挡时开始");return;}
            sessionPkg=Screen.str(n.getPackageName());window=n.getWindowId();generation++;
            bottom=new Batch.Bottom();started=SystemClock.elapsedRealtime();
            running=true;steps=extra=empty=0;gesture=afterMove=scrollEvent=loadWait=false;
            message="检查页面标题";update();schedule(220);
        }catch(RuntimeException e){pause("启动失败");}finally{if(n!=null)n.recycle();}
    }
    final Runnable scanTask=()->{try{scan();}catch(RuntimeException e){pause("节点读取异常");}};
    void schedule(long ms){h.removeCallbacks(scanTask);h.postDelayed(scanTask,ms);}
    final Runnable timeout=()->{if(running&&gesture)pause("手势超时");};
    void scan(){
        if(!running||gesture||capturing)return;
        loadWait=false;lastScan=SystemClock.uptimeMillis();
        Screen s;
        AccessibilityNodeInfo n=root();
        try{
            if(!clear(n)){pause("窗口变化或遮挡");return;}
            Rect r=new Rect();n.getBoundsInScreen(r);
            s=new Screen(n,heading(),sessionPkg,r,exclusions);
        }finally{if(n!=null)n.recycle();}
        if(s.blocked||s.partial){pause(s.blocked?"疑似弹窗或编辑页":"节点树不完整");return;}
        if(s.loading){
            bottom.observe("",0,false,true);
            if(++extra>3){pause("加载超时");return;}
            message="等待加载";update();loadWait=true;schedule(1800);return;
        }
        extra=0;
        if(!s.header){pause("页面标题未匹配或不可读");return;}
        if(s.hits.isEmpty()){
            if(++empty>1){pause("无可用标题节点");return;}
            schedule(1200);return;
        }
        empty=0;
        int added=0;String now=Instant.now().toString();
        ArrayList<String> visible=new ArrayList<>();
        for(Screen.Hit hit:s.hits)visible.add(hit.title);
        for(int i=0;i<visible.size();i++){
            if(data.addVisible(visible,i,now)){
                added++;if(data.count()%10==0&&!persist("采集中")){pause("保存失败");return;}
            }
        }
        if(pref.getBoolean("images",false) && Build.VERSION.SDK_INT>=34){
            List<Covers.Crop> plan=Covers.plan(s,data,visible);
            Usb.note("nodes="+s.hits.size()+" posters="+s.posters.size()+" crop="+plan.size()+" total="+data.count()+" saved="+data.covers());
            if(!plan.isEmpty()){requestCovers(s,plan,added);return;}
        }
        advance(s,added);
    }
    final Runnable captureTimeout=()->{if(capturing)pause("封面超时，已暂停");};
    void requestCovers(Screen s,List<Covers.Crop> plan,int added){
        if(!running||s.window!=window||!s.pkg.equals(sessionPkg))return;
        final int version=generation;
        if(new android.os.StatFs(getFilesDir().getPath()).getAvailableBytes()<256L*1024*1024){
            pause("存储空间不足");return;
        }
        capturing=true;h.postDelayed(captureTimeout,10000);
        takeScreenshotOfWindow(window,getMainExecutor(),new TakeScreenshotCallback(){
            @Override public void onFailure(int error){
                if(version==generation&&running)pause("窗口截图受限 "+error);
            }
            @Override public void onSuccess(ScreenshotResult shot){
                boolean sent=false;
                try{
                    if(!running||version!=generation||!capturing)return;
                    AccessibilityNodeInfo activeRoot=root();
                    try{
                        if(!clear(activeRoot)){pause("窗口切换，已取消");return;}
                        Rect bounds=new Rect();activeRoot.getBoundsInScreen(bounds);
                        Screen verified=new Screen(activeRoot,s.name,s.pkg,bounds,exclusions);
                        if(!Covers.same(s,verified)){
                            capturing=false;h.removeCallbacks(captureTimeout);
                            if(mode==2)schedule(420);else pause("列表变化，已跳过封面");
                            return;
                        }
                    }finally{if(activeRoot!=null)activeRoot.recycle();}
                    int w=getResources().getDisplayMetrics().widthPixels,height=getResources().getDisplayMetrics().heightPixels;
                    final Batch current=data;
                    final Usb session=Usb.live;
                    Main.io.execute(()->{
                        boolean success=false;
                        try{Covers.extract(session,s,plan,shot,w,height);success=true;}
                        catch(Exception|OutOfMemoryError ex){/* No image or title data goes into logs. */}
                        final boolean ok=success;
                        h.post(()->{
                            if(current==data){
                                for(Covers.Crop c:plan)if(c.saved!=null)c.entry.cover=c.saved;
                                if(!persist(current.state)){pause("进度写入失败");return;}
                            }
                            if(!running||version!=generation)return;
                            h.removeCallbacks(captureTimeout);capturing=false;
                            if(!ok){pause("封面写入失败");return;}
                            try{advance(s,added);}catch(RuntimeException e){pause("窗口异常");}
                        });
                    });
                    sent=true;
                }catch(RuntimeException e){pause("封面校验失败");}
                finally{if(!sent)shot.getHardwareBuffer().close();}
            }
        });
    }
    void advance(Screen s,int added){
        if(!running)return;
        if(!persist("USB")){pause("断开");return;}
        boolean moved=mode==1?afterMove:scrollEvent;
        boolean end=bottom.observe(s.fingerprint(),added,moved,false);
        scrollEvent=false;afterMove=false;
        if(mode==0){pause("试读完成");notifyUser("已试读，请在电脑核对标题");return;}
        if(end){pause("疑似触底，已保存");return;}
        message=mode==1?"自动 · "+bottom.still+"/6":"手动监听";
        update();
        if(mode==2){schedule(1400);return;}
        if(steps>=4000){pause("滑动次数达上限");return;}
        int w=getResources().getDisplayMetrics().widthPixels,height=getResources().getDisplayMetrics().heightPixels;
        int y1=(int)(height*.72f),y2=(int)(height*.32f),x=w/2;
        boolean safe=false;
        for(int i=0;i<6;i++){
            x=(int)(w*(.45f+random.nextFloat()*.1f));
            if(s.safe(x,y2,y1)){safe=true;break;}
        }
        if(!safe){pause("路径不安全，改手动");return;}
        AccessibilityNodeInfo check=root();
        try{
            if(!clear(check)){pause("滑动前窗口变化");return;}
            Rect bounds=new Rect();check.getBoundsInScreen(bounds);
            Screen latest=new Screen(check,heading(),sessionPkg,bounds,exclusions);
            if(!latest.header||latest.partial||latest.blocked||!latest.safe(x,y2,y1)){
                pause("滑动前路径变化");return;
            }
            if(latest.loading||!s.fingerprint().equals(latest.fingerprint())){schedule(1200);return;}
        }
        finally{if(check!=null)check.recycle();}
        swipe(x,y1,y2);
    }
    void swipe(int x,int from,int to){
        if(!running||mode!=1||!attached||from-to<100){pause("手势条件不足");return;}
        Path path=new Path();path.moveTo(x,from);path.lineTo(x,to);
        GestureDescription.StrokeDescription stroke=new GestureDescription.StrokeDescription(path,0,450+random.nextInt(201));
        final int version=generation;gesture=true;
        boolean ok=dispatchGesture(new GestureDescription.Builder().addStroke(stroke).build(),new GestureResultCallback(){
            @Override public void onCompleted(GestureDescription g){
                if(version!=generation||!running)return;
                h.removeCallbacks(timeout);gesture=false;afterMove=true;steps++;
                schedule(Batch.SPEED[speed]+random.nextInt(speed==1?601:201));
            }
            @Override public void onCancelled(GestureDescription g){
                if(version==generation)pause("手势被取消，已暂停");
            }
        },h);
        if(!ok)pause("手势被拒，改手动");else h.postDelayed(timeout,3000);
    }


    boolean persist(String state){
        if(data==null)return true;
        data.state=state;
        try{Usb.send("csv",data.csv());return true;}catch(Exception ex){return false;}
    }
    void pause(String why){
        if(!running)return;
        generation++;running=gesture=capturing=false;h.removeCallbacks(captureTimeout);h.removeCallbacks(scanTask);h.removeCallbacks(timeout);
        persist(why);message=why;update();Usb.finish(why);
    }
    void stopSaved(){pause("停止");hide();}
    void notifyUser(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    Button action(LinearLayout line,String title,View.OnClickListener listener){
        Button b=new Button(this);b.setTextSize(12);b.setText(title);b.setPadding(0,0,0,0);b.setMinWidth(0);b.setMinimumWidth(0);
        b.setSingleLine();b.setOnClickListener(listener);line.addView(b,new LinearLayout.LayoutParams(0,dp(40),1));return b;
    }
    void show(){
        if(attached||!armed||data==null)return;
        bar=new LinearLayout(this);bar.setOrientation(LinearLayout.VERTICAL);bar.setBackgroundColor(0xee163747);
        label=new TextView(this);label.setTextColor(Color.WHITE);label.setTextSize(13);label.setGravity(Gravity.CENTER);label.setSingleLine();
        bar.addView(label,new LinearLayout.LayoutParams(-1,dp(27)));
        LinearLayout line=new LinearLayout(this);bar.addView(line);
        action(line,"开始/继续",v->start());action(line,"暂停",v->pause("已暂停"));action(line,"停止保存",v->stopSaved());
        LinearLayout switches=new LinearLayout(this);bar.addView(switches);
        modeButton=action(switches,"",v->notifyUser("请在归档工具内选择模式后重新接收"));
        speedButton=action(switches,"",v->{speed=(speed+1)%3;update();});
        int width=Math.min(dp(326),getResources().getDisplayMetrics().widthPixels-dp(10));
        params=new WindowManager.LayoutParams(width,-2,WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,PixelFormat.TRANSLUCENT);
        params.setTitle("列表归档控制");params.gravity=Gravity.TOP|Gravity.LEFT;params.x=dp(4);
        label.setOnTouchListener(new View.OnTouchListener(){
            int x,y;
            public boolean onTouch(View v,MotionEvent e){
                if(e.getActionMasked()==MotionEvent.ACTION_DOWN){x=(int)e.getRawX()-params.x;y=(int)e.getRawY()-params.y;}
                if(e.getActionMasked()==MotionEvent.ACTION_MOVE&&attached){
                    params.x=Math.max(0,Math.min(getResources().getDisplayMetrics().widthPixels-bar.getWidth(),(int)e.getRawX()-x));
                    params.y=Math.max(0,Math.min((int)(getResources().getDisplayMetrics().heightPixels*.27f)-bar.getHeight()-dp(32),(int)e.getRawY()-y));
                    wm.updateViewLayout(bar,params);
                }
                return true;
            }
        });
        wm.addView(bar,params);attached=true;update();
    }
    void update(){
        if(!attached||data==null)return;
        label.setText("["+data.name+"] "+data.count()+"/"+(data.target==0?"?":String.valueOf(data.target))+" 图"+data.covers()+" | "+message);
        modeButton.setText(Batch.MODES[mode]+" ↻");speedButton.setText(Batch.LABELS[speed]+" ↻");
        int before=params.flags;
        if(running)params.flags|=WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        else params.flags&=~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if(before!=params.flags)try{wm.updateViewLayout(bar,params);}catch(RuntimeException e){hide();}
    }
    void hide(){if(attached){attached=false;try{wm.removeViewImmediate(bar);}catch(RuntimeException ignored){}}}
    @Override public void onInterrupt(){pause("系统中断");}
    @Override public void onDestroy(){
        pause("服务关闭");hide();h.removeCallbacksAndMessages(null);
        if(registered)unregisterReceiver(off);if(active==this)active=null;super.onDestroy();
    }
}
