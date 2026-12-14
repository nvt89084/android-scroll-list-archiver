package local.list.archiver;

import android.accessibilityservice.AccessibilityService.ScreenshotResult;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.hardware.HardwareBuffer;
import android.net.Uri;

import java.io.*;
import java.util.*;

/** Local-only poster extraction from a verified single application window, API 34+. */
final class Covers {
    static final class Crop {
        final Batch.Entry entry;
        final Rect area;
        final int slot;
        String saved;
        Crop(Batch.Entry e,Rect r,int i){entry=e;area=r;slot=i;}
    }
    static boolean same(Screen before,Screen after){
        if(!after.header||after.blocked||after.loading||after.partial||before.window!=after.window||
                !before.screen.equals(after.screen)||before.hits.size()!=after.hits.size())return false;
        for(int i=0;i<before.hits.size();i++){
            Screen.Hit a=before.hits.get(i),b=after.hits.get(i);
            if(!a.title.equals(b.title)||!a.rect.equals(b.rect))return false;
        }
        return true;
    }
    static Rect locate(Screen s,Screen.Hit hit){
        Rect t=hit.rect, view=s.screen;
        int w=view.width(),h=view.height();
        if(t.width()>w*.44||t.height()>h*.37)return null;
        Rect best=null;
        int distance=Integer.MAX_VALUE;
        for(Rect img:s.posters){
            boolean parent=t.contains(img);
            int gap=t.top-img.bottom;
            if(!parent&&(gap< -h*.012||gap>h*.065||t.centerX()<img.left-w*.02||t.centerX()>img.right+w*.02))continue;
            int score=parent?0:Math.abs(gap)+Math.abs(img.left-t.left);
            if(score<distance){best=new Rect(img);distance=score;}
        }
        if(best==null){
            // The app sometimes exposes only title labels. Require a regular three-column row.
            int col=Math.max(0,Math.min(2,(t.centerX()-view.left)*3/w));
            int cx=view.left+Math.round(w*(.176f+.324f*col));
            int width=Math.round(w*.297f),height=Math.round(width*1.40f);
            int left=cx-width/2;
            if(Math.abs(t.left-left)>w*.045||t.right>cx+width/2+w*.03)return null;
            boolean peer=false;
            for(Screen.Hit other:s.hits)if(other!=hit&&Math.abs(other.rect.top-t.top)<h*.024
                    &&Math.abs(other.rect.left-t.left)>w*.24)peer=true;
            if(!peer&&s.hits.size()<3&&s.posters.isEmpty())return null;
            if(!peer&&col!=0&&s.hits.size()<3)return null;
            int top=t.height()>h*.16?t.top:t.top-Math.round(w*.018f)-height;
            best=new Rect(left,top,left+width,top+height);
        }
        if(!view.contains(best)||best.top<view.top+h*.065||best.bottom>view.bottom-h*.012)return null;
        if(!s.scroll.isEmpty()&&!s.scroll.contains(best))return null;
        for(Rect unsafe:s.avoid)if(Rect.intersects(best,unsafe))return null;
        for(Screen.Hit other:s.hits)if(other!=hit&&best.contains(other.rect.centerX(),other.rect.centerY()))return null;
        best.inset(Math.max(1,best.width()/60),Math.max(1,best.height()/70));
        return best;
    }
    static List<Crop> plan(Screen s,Batch b,List<String> titles){
        ArrayList<Crop> plan=new ArrayList<>();
        HashSet<Batch.Entry> assigned=new HashSet<>();
        for(int i=0;i<s.hits.size();i++){
            Batch.Entry e=b.resolve(titles,i);
            if(e==null||!e.cover.isEmpty()||assigned.contains(e))continue;
            Rect r=locate(s,s.hits.get(i));
            if(r==null)continue;
            boolean duplicate=false;
            for(Crop c:plan)if(Rect.intersects(c.area,r)){duplicate=true;break;}
            if(!duplicate){assigned.add(e);plan.add(new Crop(e,r,i));}
        }
        return plan;
    }
    static boolean blank(Bitmap b){
        int min=255,max=0,count=0,edges=0;
        for(int y=8;y<b.getHeight()-8;y+=8){
            int prev=-1;
            for(int x=8;x<b.getWidth()-8;x+=8){
                int p=b.getPixel(x,y);
                int v=(Color.red(p)+Color.green(p)*2+Color.blue(p))/4;
                if(prev>=0&&Math.abs(v-prev)>9)edges++;
                prev=v;min=Math.min(min,v);max=Math.max(max,v);count++;
            }
        }
        return max-min<38||edges*25<count;
    }
    static void extract(Usb session,Screen s,List<Crop> plan,ScreenshotResult result,int dw,int dh)throws IOException{
        Bitmap hardware=null,frame=null;
        try(HardwareBuffer buffer=result.getHardwareBuffer()){
            hardware=Bitmap.wrapHardwareBuffer(buffer,result.getColorSpace());
            if(hardware==null)throw new IOException("窗口不可读");
            frame=hardware.copy(Bitmap.Config.ARGB_8888,false);
            if(frame==null)throw new IOException("图像不可用");
            Rect root=s.screen;
            boolean full=frame.getWidth()==dw && (frame.getHeight()==dh||
                (root.left==0&&frame.getHeight()>=root.bottom&&frame.getHeight()<=root.bottom+dw/4));
            if(!full&&(frame.getWidth()!=root.width()||frame.getHeight()!=root.height()))throw new IOException("坐标不匹配");
            for(Crop crop:plan){
                Rect r=new Rect(crop.area);
                if(!full)r.offset(-root.left,-root.top);
                if(r.left<0||r.top<0||r.right>frame.getWidth()||r.bottom>frame.getHeight())continue;
                Bitmap picture=Bitmap.createBitmap(frame,r.left,r.top,r.width(),r.height());
                try{
                    if(blank(picture))continue;
                    crop.saved=publish(session,picture);
                }finally{picture.recycle();}
            }
        }finally{if(frame!=null)frame.recycle();if(hardware!=null)hardware.recycle();}
    }
    static String publish(Usb session,Bitmap img)throws IOException{
        String dir="covers/";

        ByteArrayOutputStream buf=new ByteArrayOutputStream();
        if(!img.compress(Bitmap.CompressFormat.JPEG,91,buf))throw new IOException();
        return dir+session.image(buf.toByteArray());
    }
}
