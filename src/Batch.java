package local.list.archiver;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

final class Batch {
    static final String[] MODES={"单次试读","自动慢滑","手动监听"};
    static final int[] SPEED={1800,1200,800};
    static final String[] LABELS={"稳妥 1.8s","标准 1.2s","较快 0.8s"};
    static Set<String> exclusions(String input){
        Set<String> out=new HashSet<>();
        for(String line:input.split("\\r?\\n")){
            String value=line.trim();
            if(!value.isEmpty())out.add(value);
        }
        return out;
    }
    static boolean safeName(String s){
        return s!=null&&!s.isEmpty()&&s.length()<=40&&!s.matches("(?s).*[\\p{Cntrl}/\\\\:*?\"<>|].*")
            &&!s.equals(".")&&!s.equals("..")&&!sensitive(s);
    }
    static final Pattern SECRET=Pattern.compile("(?i)验证码|密码|手机号|登录|身份证|支付|绑定手机|cookie|token|sessionid|https?://|@|\\d{7,}|[a-zA-Z0-9_=-]{24,}");
    static boolean sensitive(String s){return SECRET.matcher(s).find();}
    static final Pattern NOISE=Pattern.compile(
        "首页|我的|合集|已显示全部内容|(?:第?\\d+集[/／])?更新至\\d+集|推荐|关注|搜索|发现|作品|收藏|收藏夹|点赞|历史|全部|预约|预告|返回|展开|收起|添加|新增|添加作品|全选|编辑|删除|分享|移动|管理|取消|确定|取消收藏|更多|广告|公开|私密|仅自己可见|已下架|未看过|未观看|已看完|已追平|已完结|完结|连载中|更新中|立即观看|继续观看|继续播放|播放|看全集|全集|加载中[.…。]*|没有更多了?|已到底[啦了]?|到底了|下拉刷新|上拉加载更多|重试|反馈|下载|关闭|去看看|去领取|领金币|看广告|跳过|昨天|今天|刚刚|昨天\\s*\\d+:\\d+|[\\d,，.万亿]+[次人赞万亿播放收藏]*|[\\d\\s:：/年月日时分秒.%-]+|[\\d.]+(?:分钟|小时|天|秒)前|(?:全|第|共|已看|看至|看到|看过|续看|更新至|已更新至|播放至|正在看|上次看到)*第?\\s*\\d+\\s*[集章话期部条]?(?:\\s*[/／·共]\\s*\\d+\\s*[集章话期部条]?)?(?:内容|剧集|完结|全|已看完)?(?:[ ·|]+(?:公开|私密|仅自己可见))?|[＊*…⋯.]+");
    static String clean(CharSequence text,CharSequence desc){
        if(text==null||text.toString().trim().isEmpty())text=desc;
        if(text==null||text.length()>160)return null;
        String s=text.toString().trim();
        if(s.isEmpty()||sensitive(s))return null;
        s=s.split("[\\r\\n]+",2)[0].trim();
        if(s.isEmpty()||NOISE.matcher(s).matches()||s.matches(".*(?:\\d+集[/／]\\d+集|\\d+条内容|\\d+集已完结|广告跳转).*"))return null;
        return s;
    }
    static boolean masked(String s){return s!=null&&s.matches("[*＊]{3,}");}
    static boolean truncated(String s){return s.contains("…")||s.contains("...")||s.contains("⋯");}
    static final class Entry {
        final String title,time; final int order;
        String cover="";
        Entry(String title,String time,int order){this.title=title;this.time=time;this.order=order;}
    }
    final String name;
    int target;
    String state="未开始";
    final LinkedHashMap<String,Entry> items=new LinkedHashMap<>();
    Batch(String name,int target){
        if(!safeName(name)||target<0)throw new IllegalArgumentException("列表名称或数量无效");
        this.name=name;this.target=target;
    }
    boolean add(String title,String time){
        if(title==null)return false;
        if(masked(title)){items.put("#mask:"+items.size()+":*",new Entry(title,time,items.size()+1));return true;}
        if(items.containsKey(title))return false;
        items.put(title,new Entry(title,time,items.size()+1));return true;
    }
    // Merge a visible run of masked titles by its nearest named neighbour.
    boolean addVisible(List<String> visible,int index,String time){
        String s=visible.get(index);
        if(!masked(s))return add(s,time);
        int left=index-1,right=index+1;
        while(left>=0&&masked(visible.get(left)))left--;
        while(right<visible.size()&&masked(visible.get(right)))right++;
        Entry prev=left>=0?items.get(visible.get(left)):null;
        Entry next=right<visible.size()?items.get(visible.get(right)):null;
        if(prev==null&&next==null&&count()!=0&&left<0)return false;
        ArrayList<Entry> all=new ArrayList<>(items.values());
        int start=prev!=null?prev.order:(next!=null?next.order-1:0);
        if(prev==null)while(start>0&&masked(all.get(start-1).title))start--;
        int pos=start+index-left-1;
        if(pos>all.size()||(pos<all.size()&&masked(all.get(pos).title)))return false;
        all.add(pos,new Entry(s,time,pos+1));
        items.clear();
        for(Entry e:all){
            add(e.title,e.time);
            Entry copy=items.get(masked(e.title)?"#mask:"+(count()-1)+":*":e.title);
            copy.cover=e.cover;
        }
        return true;
    }
    Entry resolve(List<String> titles,int index){
        String s=titles.get(index);
        if(!masked(s))return items.get(s);
        int left=index-1,right=index+1;
        while(left>=0&&masked(titles.get(left)))left--;
        while(right<titles.size()&&masked(titles.get(right)))right++;
        Entry a=left>=0?items.get(titles.get(left)):null;
        Entry b=right<titles.size()?items.get(titles.get(right)):null;
        int pos=a!=null?a.order+index-left-1:b!=null?b.order-1-(right-index):-1;
        return pos<0?null:items.get("#mask:"+pos+":*");
    }
    int covers(){int n=0;for(Entry e:items.values())if(!e.cover.isEmpty())n++;return n;}
    int hidden(){int n=0;for(Entry e:items.values())if(masked(e.title))n++;return n;}
    int count(){return items.size();}
    int cuts(){int n=0;for(Entry e:items.values())if(truncated(e.title))n++;return n;}
    void store(OutputStream out)throws IOException{
        DataOutputStream d=new DataOutputStream(new BufferedOutputStream(out));
        d.writeInt(0x464C4403);d.writeUTF(name);d.writeInt(target);d.writeUTF(state);d.writeInt(count());
        for(Entry e:items.values()){d.writeUTF(e.title);d.writeUTF(e.time);d.writeUTF(e.cover);}
        d.flush();
    }
    static Batch load(InputStream in)throws IOException{
        DataInputStream d=new DataInputStream(new BufferedInputStream(in));
        int version=d.readInt();if(version!=0x464C4402&&version!=0x464C4403)throw new IOException("进度版本不匹配");
        Batch b=new Batch(d.readUTF(),d.readInt());b.state=d.readUTF();
        int n=d.readInt();if(n<0||n>1000000)throw new IOException("进度异常");
        for(int i=0;i<n;i++){
            String title=d.readUTF();
            if(!b.add(title,d.readUTF()))throw new IOException("进度重复");
            if(version==0x464C4403)b.items.get(masked(title)?"#mask:"+i+":*":title).cover=d.readUTF();
        }
        return b;
    }
    static String cell(String v){
        if(!v.isEmpty()&&"=+-@\t\r".indexOf(v.charAt(0))>=0)v="'"+v;
        return "\""+v.replace("\"","\"\"")+"\"";
    }
    byte[] csv(){
        StringBuilder s=new StringBuilder("\ufeff序号,列表,标题,是否疑似截断,采集时间,状态,封面相对路径\r\n");
        for(Entry e:items.values())s.append(e.order).append(',').append(cell(name)).append(',')
            .append(cell(masked(e.title)?"":e.title)).append(',').append(truncated(e.title)?"是":"否").append(',')
            .append(cell(e.time)).append(',').append(masked(e.title)?"下架或遮挡":"可读").append(',')
            .append(cell(e.cover)).append("\r\n");
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }
    static final class Bottom {
        int still; String last;
        boolean observe(String fingerprint,int added,boolean moved,boolean loading){
            if(loading){still=0;return false;}
            still=moved&&added==0&&!fingerprint.isEmpty()&&fingerprint.equals(last)?still+1:0;
            last=fingerprint;return still>=6;
        }
    }
}
