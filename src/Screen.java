package local.list.archiver;

import android.graphics.Rect;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.*;
import java.util.regex.Pattern;

/** A transient snapshot. No node references or screen content are persisted here. */
final class Screen {
    static final Pattern AVOID=Pattern.compile("(?i)(?:^|[/_])(banner|ad|ads|float|popup|toast|dialog|toolbar|bottom_nav|operation|recommend|reward|avatar)(?:_|$)");
    static final Pattern TITLE=Pattern.compile("(?i)(title|series_name|book_name|drama_name|video_name)");
    static final Pattern CONTROL=Pattern.compile("(?i)(Button|EditText|TextInput|CheckBox|RadioGroup|Switch|SeekBar|WebView|Spinner|ProgressBar)");
    static final class Hit {
        String title;Rect rect;int rank;
        Hit(String t,Rect r,int priority){title=t;rect=r;rank=priority;}
    }
    final ArrayList<Hit> hits=new ArrayList<>();
    final ArrayList<Rect> posters=new ArrayList<>(),badges=new ArrayList<>();
    final ArrayList<Rect> avoid=new ArrayList<>();
    final Rect screen,scroll=new Rect();
    final String name,pkg;
    final int window;
    int visited;
    boolean header,loading,blocked,partial;
    long deadline;
    final Set<String> exclusions;
    Screen(AccessibilityNodeInfo root,String name,String pkg,Rect area,Set<String> exclusions){
        this.exclusions=exclusions;
        this.name=name;this.pkg=pkg;screen=area;window=root.getWindowId();
        deadline=SystemClock.uptimeMillis()+1300;
        walk(root,0,false,false);
        // A delisted card may expose only the badge and no stars.
        for(Rect badge:badges){
            int col=(badge.centerX()-screen.left)*3/screen.width();
            int left=screen.left+Math.round(screen.width()*(.025f+.324f*col));
            int y=badge.top+Math.round(screen.width()*.415f);
            for(Rect image:posters)if(image.contains(badge.centerX(),badge.centerY()))y=image.bottom+screen.width()/50;
            boolean found=false;
            int baseline=-1;
            for(Hit item:hits)if(Math.abs(item.rect.top-y)<screen.height()*.055){
                if(Math.abs(item.rect.left-left)<screen.width()*.14){
                    item.title="****";found=true;
                }
                else baseline=item.rect.top;
            }
            if(!found&&baseline>screen.top&&baseline<screen.bottom-screen.height()/35)
                hits.add(new Hit("****",new Rect(left,baseline,left+screen.width()/7,baseline+screen.height()/48),0));
        }
        hits.sort(Comparator.comparingInt((Hit h)->h.rect.top).thenComparingInt(h->h.rect.left));
        // Slight differences in text baseline within the same grid row.
        int band=Math.max(4,screen.height()/65);
        for(int i=0;i<hits.size();){
            int j=i+1;
            while(j<hits.size() && hits.get(j).rect.top-hits.get(i).rect.top<band)j++;
            hits.subList(i,j).sort(Comparator.comparingInt(h->h.rect.left));i=j;
        }
    }
    static String str(CharSequence s){return s==null?"":s.toString().trim();}
    void walk(AccessibilityNodeInfo node,int depth,boolean inList,boolean item){
        if(++visited>6000 || depth>64 || SystemClock.uptimeMillis()>deadline){partial=true;return;}
        if(node==null||node.getWindowId()!=window||!pkg.contentEquals(str(node.getPackageName())))return;
        String type=str(node.getClassName()),id=str(node.getViewIdResourceName());
        if(node.isPassword()||node.isEditable()||type.contains("EditText")){blocked=true;return;}
        Rect b=new Rect();node.getBoundsInScreen(b);
        boolean visible=node.isVisibleToUser()&&b.intersect(screen);
        boolean ad=AVOID.matcher(id).find();
        boolean dialog=type.contains("Dialog")||type.contains("PopupWindow")||id.contains("dialog_root");
        if(visible&&dialog){blocked=true;return;}
        if(visible&&(ad||CONTROL.matcher(type).find())){
            avoid.add(b);
            if(type.contains("ProgressBar")&&b.centerY()>screen.centerY())loading=true;
            if(ad||type.contains("WebView"))return;
        }
        boolean big=b.height()>screen.height()*.28 && b.width()>screen.width()*.55;
        boolean container=visible&&big&&(node.isScrollable()||node.getCollectionInfo()!=null||
            type.contains("RecyclerView")||type.contains("ListView")||type.contains("GridView")||type.contains("ScrollView"));
        if(container&&b.width()*b.height()>scroll.width()*scroll.height())scroll.set(b);
        boolean card=item||node.getCollectionItemInfo()!=null||(node.isClickable()&&b.height()<screen.height()*.65&&b.width()>=screen.width()*.16&&b.height()>=screen.height()*.055);
        if(visible){
            CharSequence text=node.getText();
            String s=str(text);
            CharSequence desc=s.isEmpty()?node.getContentDescription():null;
            String raw=s.isEmpty()?str(desc):s;
            if(raw.equals("已下架")&&!ad&&b.width()<screen.width()/4)badges.add(new Rect(b));
            double ratio=b.height()/(double)b.width();
            if(!ad&&b.width()>screen.width()*.19&&b.width()<screen.width()*.43&&ratio>1.28&&ratio<1.55
                 &&(type.contains("Image")||id.contains("cover")||inList||card))posters.add(new Rect(b));
            if(raw.matches(".*(加载中|正在加载|请稍候).*"))loading=true;
            if(raw.matches("加载失败.*|已断开连接.*|确认删除.*|确定删除.*|移出收藏夹.*|取消收藏.*|确认支付.*|立即登录|安全验证|请输入验证码|全选|完成编辑|批量管理|选中\\d+.*|继续支付|开启通知|同意并继续|我知道了|跳过广告|领取奖励|稍后再说")){
                blocked=true;return;
            }
            int cy=b.centerY()-screen.top;
            boolean heading=cy<screen.height()*.21 && raw.equals(name);
            if(heading)header=true;
            boolean titleId=TITLE.matcher(id).find();
            boolean textView=type.endsWith("TextView")||type.endsWith("View")||type.endsWith("ImageView");
            boolean leaf=node.getChildCount()==0;
            if(!heading && !ad && !CONTROL.matcher(type).find()&&cy>screen.height()*.085&&cy<screen.height()*.975
                && b.height()<screen.height()*.62 && (inList||card||titleId)
                && (titleId||textView||leaf||card) && raw.length()>0){
                String t=Batch.clean(text,desc);
                if(t==null&&Batch.masked(raw)&&(inList||card||titleId)){
                    // Stars in the secondary progress line must not form a second entry.
                    for(Hit old:hits)if(Batch.masked(old.title)&&Math.abs(old.rect.left-b.left)<screen.width()/8
                        &&Math.abs(old.rect.centerY()-b.centerY())<screen.height()/15)return;
                    t=raw;
                }
                if(t!=null&&!t.equals(name)&&!exclusions.contains(t)){
                    int rank=(s.isEmpty()?0:4)+(titleId?2:0)+(leaf?1:0);
                    // A child's title takes precedence over its parent's compound description.
                    boolean use=true;
                    for(Iterator<Hit> it=hits.iterator();it.hasNext();){
                        Hit old=it.next();
                        if(old.rect.contains(b)||b.contains(old.rect)){
                            if(old.rank>=rank){use=false;break;}
                            it.remove();
                        }
                    }
                    if(use)hits.add(new Hit(t,b,rank));
                }
            }
        }
        int n=node.getChildCount();
        for(int i=0;i<n&&!partial&&!blocked;i++){
            if(SystemClock.uptimeMillis()>deadline||i>6000){partial=true;break;}
            AccessibilityNodeInfo c=node.getChild(i);
            if(c!=null)try{walk(c,depth+1,inList||container,card&&!container);}finally{c.recycle();}
        }
    }
    String fingerprint(){
        StringBuilder s=new StringBuilder();
        for(int i=Math.max(0,hits.size()-3);i<hits.size();i++){
            Hit h=hits.get(i);s.append(h.title).append('/').append(h.rect.bottom/12).append('|');
        }
        return s.toString();
    }
    boolean safe(int x,int top,int bottom){
        if(!scroll.contains(x,top)||!scroll.contains(x,bottom))return false;
        int m=Math.max(6,screen.width()/60);
        for(Rect r:avoid)if(Rect.intersects(r,new Rect(x-m,top-m,x+m,bottom+m)))return false;
        return true;
    }
}
