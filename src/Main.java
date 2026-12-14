package local.list.archiver;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Main extends Activity {
    static final ExecutorService io=Executors.newSingleThreadExecutor();
    static final AtomicBoolean ready=new AtomicBoolean();

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        SharedPreferences p=getSharedPreferences(Reader.PREF,MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);
        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(40,90,40,40);
        scroll.addView(form);
        TextView intro=new TextView(this);
        intro.setText("本地列表归档\n仅用于已获授权的列表。请先手动开启本工具的无障碍服务。只连接可信调试电脑，允许后由电脑发起一次接收。");
        form.addView(intro);
        EditText pkg=new EditText(this), title=new EditText(this);
        pkg.setSingleLine();title.setSingleLine();
        pkg.setHint("目标包名，例如 com.example.targetapp");
        title.setHint("列表顶部的固定标题（精确匹配）");
        pkg.setText(p.getString("package",""));
        title.setText(p.getString("heading",""));
        form.addView(pkg);form.addView(title);
        EditText excluded=new EditText(this);
        excluded.setHint("可选：排除的完整文字，每行一项");
        excluded.setMaxLines(5);
        excluded.setText(p.getString("exclude",""));
        form.addView(excluded);
        Spinner mode=new Spinner(this);
        mode.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,Batch.MODES));
        mode.setSelection(p.getInt("mode",0));form.addView(mode);
        CheckBox images=new CheckBox(this);
        images.setText("裁剪目标窗口的三列卡片封面并传给电脑（Android 14+）");
        images.setEnabled(android.os.Build.VERSION.SDK_INT>=34);
        form.addView(images);
        TextView status=new TextView(this);
        Button ok=new Button(this);ok.setText("保存并允许一次 USB 接收");
        ok.setOnClickListener(v->{
            ready.set(false);
            String name=pkg.getText().toString().trim(), header=title.getText().toString().trim();
            if(!name.matches("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")
                ||name.equals(getPackageName())||!Batch.safeName(header)){
                status.setText("请检查包名与页面标题，避免敏感信息或特殊字符");return;
            }
            if(Usb.live!=null){status.setText("请先停止接收");return;}
            Reader r=Reader.active;
            if(r==null){status.setText("请先开启无障碍服务");return;}
            String rules=excluded.getText().toString();
            if(rules.length()>4096){status.setText("排除规则最多 4096 字符");return;}
            p.edit().putString("exclude",rules).putString("package",name).putString("heading",header)
                .putBoolean("images",images.isChecked()).putInt("mode",mode.getSelectedItemPosition()).apply();
            r.configure();
            ready.set(true);
            status.setText("已允许一次连接。请打开指定列表，在电脑开始接收。");
        });
        form.addView(ok);
        Button cancel=new Button(this);cancel.setText("撤销待接收授权");
        cancel.setOnClickListener(v->{ready.set(false);status.setText("已撤销待接收授权");});
        form.addView(cancel);form.addView(status);setContentView(scroll);
    }
}
