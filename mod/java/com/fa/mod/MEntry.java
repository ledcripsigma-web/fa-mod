package com.fa.mod;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

public class MEntry {
    private static volatile boolean natOn = false;
    private static Activity act;
    private static WindowManager wm;
    private static EspCanvas esp;
    private static BtnDot btn;
    private static BtnDot aimBtn;
    private static LinearLayout menu;
    private static boolean viewsIn = false;
    private static SharedPreferences p;

    private static final String K_ESP="esp", K_DIST="dist", K_LINES="lines",
        K_AIM="aim", K_FOV="fov", K_SM="sm", K_BSIZE="bsize",
        K_MOPAC="mopac", K_BTNOPC="btnopc", K_HEAD="pick_head", K_MODE="pick_mode";

    public static void start(Context c){
        if(c instanceof Activity && act==null){ act=(Activity)c; }
        if(act!=null) tryAttach();
        else{
            final Context cc=c;
            new Thread(new Runnable(){ public void run(){
                for(int i=0;i<60 && act==null;i++) sleepms(500);
                if(act!=null) tryAttach();
            }}).start();
        }
    }

    private static void sleepms(long ms){ try{ Thread.sleep(ms); }catch(Exception e){} }

    private static synchronized void tryAttach(){
        if(viewsIn||act==null) return;
        try{
            wm=(WindowManager)act.getSystemService(Context.WINDOW_SERVICE);
            p=act.getSharedPreferences("fa_mod",Context.MODE_PRIVATE);
            if(!natOn){
                System.load(extractLib());
                natStart();
                natOn=true;
            }
            buildViews();
            viewsIn=true;
            pushCfg();
        }catch(Throwable t){}
    }

    private static String extractLib() throws Exception {
        java.io.File dir=act.getCodeCacheDir();
        java.io.File so=new java.io.File(dir,"libfa.so");
        if(!so.exists()){
            java.util.zip.ZipFile zf=new java.util.zip.ZipFile(act.getApplicationInfo().sourceDir);
            java.util.zip.ZipEntry ze=null;
            String[] names={"modlib/libfa.so","lib/arm64-v8a/libfa.so"};
            for(String nn:names){ ze=zf.getEntry(nn); if(ze!=null)break; }
            if(ze==null){ zf.close(); throw new IllegalStateException("no lib"); }
            java.io.InputStream is=zf.getInputStream(ze);
            java.io.FileOutputStream os=new java.io.FileOutputStream(so);
            byte[] b=new byte[16384]; int r;
            while((r=is.read(b))>0) os.write(b,0,r);
            os.close(); is.close(); zf.close();
        }
        return so.getAbsolutePath();
    }

    private static void buildViews(){
        // esp layer
        WindowManager.LayoutParams lep=baseLP(true);
        lep.width=ViewGroup.LayoutParams.MATCH_PARENT;
        lep.height=ViewGroup.LayoutParams.MATCH_PARENT;
        lep.x=0; lep.y=0;
        esp=new EspCanvas(act);
        wm.addView(esp,lep);

        // main button
        resizeFromCfg();
        WindowManager.LayoutParams blp=baseLP(false);
        blp.width=dip(spF(K_BSIZE,42));
        blp.height=dip(spF(K_BSIZE,42));
        blp.x=dip(16); blp.y=dip(150);
        btn=new BtnDot(act,false);
        wm.addView(btn,blp);
        btn.setOnTouchListener(dragOrClick(btn,new Runnable(){ public void run(){ toggleMenu(); }}));

        // aim hold button (only in button mode)
        WindowManager.LayoutParams alp=baseLP(false);
        alp.width=dip(Math.max(28,spF(K_BSIZE,42)*0.7f));
        alp.height=dip(Math.max(28,spF(K_BSIZE,42)*0.7f));
        alp.x=dip(16); alp.y=dip(230);
        aimBtn=new BtnDot(act,true);
        aimBtn.setOnTouchListener(holdAndDrag(aimBtn));
        refreshAimBtn(alp);
    }

    private static View.OnTouchListener holdAndDrag(final View v){
        return new View.OnTouchListener(){
            float lx,ly; boolean mv=false;
            public boolean onTouch(View vv,MotionEvent e){
                switch(e.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:
                        lx=e.getRawX(); ly=e.getRawY(); mv=false; natKey(1); return true;
                    case MotionEvent.ACTION_MOVE:{
                        float dx=e.getRawX()-lx, dy=e.getRawY()-ly;
                        if(dx*dx+dy*dy>dip(6)*dip(6)) mv=true;
                        if(mv){
                            WindowManager.LayoutParams lp=(WindowManager.LayoutParams)vv.getLayoutParams();
                            lp.x+=(int)dx; lp.y+=(int)dy;
                            clamp(lp,vv);
                            wm.updateViewLayout(vv,lp);
                            lx=e.getRawX(); ly=e.getRawY();
                        }
                        return true;}
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        natKey(0); return true;
                }
                return false;
            }
        };
    }

    private static WindowManager.LayoutParams baseLP(boolean touchable){
        WindowManager.LayoutParams lp=new WindowManager.LayoutParams();
        lp.type=WindowManager.LayoutParams.TYPE_APPLICATION;
        lp.token=act.getWindow().getAttributes().token;
        int f=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if(!touchable) f|=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        lp.flags=f;
        lp.format=android.graphics.PixelFormat.TRANSLUCENT;
        lp.gravity=Gravity.TOP|Gravity.LEFT;
        return lp;
    }

    private static void refreshAimBtn(WindowManager.LayoutParams lp){
        boolean show=p.getBoolean(K_AIM,false)&&p.getInt(K_MODE,0)==1;
        if(show&&aimBtn.getParent()==null) wm.addView(aimBtn,lp);
        else if(!show&&aimBtn.getParent()!=null) wm.removeView(aimBtn);
    }

    private static View.OnTouchListener dragOrClick(final View v,final Runnable click){
        return new View.OnTouchListener(){
            float lx,ly; boolean mv=false;
            public boolean onTouch(View vv,MotionEvent e){
                switch(e.getActionMasked()){
                    case MotionEvent.ACTION_DOWN:
                        lx=e.getRawX(); ly=e.getRawY(); mv=false; return true;
                    case MotionEvent.ACTION_MOVE:{
                        float dx=e.getRawX()-lx, dy=e.getRawY()-ly;
                        if(!mv&&dx*dx+dy*dy>dip(6)*dip(6)) mv=true;
                        if(mv){
                            WindowManager.LayoutParams lp=(WindowManager.LayoutParams)vv.getLayoutParams();
                            lp.x+=(int)dx; lp.y+=(int)dy;
                            clamp(lp,vv);
                            wm.updateViewLayout(vv,lp);
                            lx=e.getRawX(); ly=e.getRawY();
                        }
                        return true;}
                    case MotionEvent.ACTION_UP:
                        if(!mv&&click!=null) click.run();
                        return true;
                }
                return false;
            }
        };
    }

    private static void clamp(WindowManager.LayoutParams lp,View v){
        int w=act.getWindow().getDecorView().getWidth();
        int h=act.getWindow().getDecorView().getHeight();
        int vw=v.getWidth(), vh=v.getHeight();
        if(vw<1)vw=lp.width; if(vh<1)vh=lp.height;
        if(lp.x<-vw/2)lp.x=-vw/2; if(lp.x>w-vw/2)lp.x=w-vw/2;
        if(lp.y<0)lp.y=0; if(lp.y>h-vh)lp.y=h-vh;
    }

    private static void toggleMenu(){
        if(menu==null) buildMenu();
        if(menu.getParent()!=null) wm.removeView(menu);
        else wm.addView(menu,menu.getLayoutParams());
    }

    private static int dip(float d){ return Math.round(d*act.getResources().getDisplayMetrics().density); }
    private static float spF(String k,float d){ return p.getFloat(k,d); }

    private static final LinearLayout.LayoutParams LW0=new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f);

    private static LinearLayout row(){
        LinearLayout l=new LinearLayout(act);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    private static TextView txt(String s,int sz,int col,boolean bold){
        TextView t=new TextView(act);
        t.setText(s); t.setTextSize(sz); t.setTextColor(col);
        if(bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0,dip(4),0,dip(4));
        return t;
    }
    private static Button nbtn(String s){
        Button b=new Button(act,null,android.R.attr.borderlessButtonStyle);
        b.setText(s); b.setTextColor(Color.WHITE); b.setTextSize(12);
        b.setAllCaps(false); b.setMinHeight(dip(34));
        return b;
    }
    private static View div(){
        View v=new View(act);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dip(1));
        lp.setMargins(0,dip(6),0,dip(6));
        v.setBackgroundColor(0x33FFFFFF);
        v.setLayoutParams(lp);
        return v;
    }

    private static void buildMenu(){
        menu=new LinearLayout(act);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(dip(12),dip(10),dip(12),dip(10));
        GradientDrawable gd=new GradientDrawable();
        gd.setColor(Color.argb(230,10,10,12));
        gd.setCornerRadius(dip(14));
        menu.setBackground(gd);

        LinearLayout title=row();
        TextView t1=txt("мод forward assault",15,Color.WHITE,true);
        t1.setLayoutParams(LW0);
        Button bc=nbtn("закрыть");
        bc.setOnClickListener(new View.OnClickListener(){ public void onClick(View v){ toggleMenu(); }});
        title.addView(t1); title.addView(bc);
        menu.addView(title);
        menu.addView(div());

        ScrollView sc=new ScrollView(act);
        LinearLayout c=new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);

        c.addView(txt("вх",13,0xFF9AA0FF,true));
        addSwitch(c,"рамки врагов",K_ESP,false);
        addBar(c,"дальность м",K_DIST,10,240,120,5,"");
        addSwitch(c,"линия от прицела",K_LINES,false);
        c.addView(div());
        c.addView(txt("аим",13,0xFF9AA0FF,true));
        addSwitch(c,"аим",K_AIM,false);
        addBar(c,"fov",K_FOV,3,90,25,1,"");
        addBar(c,"плавность",K_SM,1,20,6,1,"");
        addPick(c,"точка",new String[]{"голова","тело"},K_HEAD);
        addPick(c,"режим",new String[]{"авто","по кнопке"},K_MODE);
        c.addView(txt("режим по кнопке: держи желтую точку на экране",11,0xFF888888,false));
        c.addView(div());
        c.addView(txt("меню и кнопка",13,0xFF9AA0FF,true));
        addBar(c,"размер кнопки",K_BSIZE,26,96,42,1,"");
        addBar(c,"прозрачность меню %",K_MOPAC,30,100,90,1,"");
        addBar(c,"прозрачность кнопки %",K_BTNOPC,10,90,55,1,"");

        sc.addView(c);
        menu.addView(sc,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dip(360)));

        WindowManager.LayoutParams mlp=baseLP(false);
        mlp.width=dip(310);
        mlp.height=ViewGroup.LayoutParams.WRAP_CONTENT;
        mlp.x=dip(16); mlp.y=dip(70);
        menu.setLayoutParams(mlp);
        applyMenuOpacity();
    }

    private static void applyMenuOpacity(){
        GradientDrawable g=(GradientDrawable)menu.getBackground();
        int a=(int)(255*(spF(K_MOPAC,90)/100f));
        g.setColor(Color.argb(Math.min(a,255),10,10,12));
        menu.invalidate();
    }

    private static void addSwitch(LinearLayout parent,final String name,final String key,boolean def){
        LinearLayout r=row();
        TextView t=txt(name,13,Color.WHITE,false);
        t.setLayoutParams(LW0);
        Switch s=new Switch(act);
        s.setChecked(p.getBoolean(key,def));
        try{
            s.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
            s.setTrackTintList(android.content.res.ColorStateList.valueOf(0x44FFFFFF));
        }catch(Throwable tt){}
        s.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener(){
            public void onCheckedChanged(CompoundButton b,boolean st){
                p.edit().putBoolean(key,st).apply(); pushCfg(); refresh();
            }
        });
        r.addView(t); r.addView(s);
        parent.addView(r);
    }

    private static void addBar(LinearLayout parent,final String name,final String key,
            final int min,final int max,final int def,final int step,final String suffix){
        final TextView lab=txt(name+"  "+fmt(spF(key,def))+suffix,12,Color.WHITE,false);
        SeekBar sb=new SeekBar(act);
        sb.setMax((max-min)/step);
        sb.setProgress(Math.round((spF(key,def)-min)/step));
        try{
            sb.getProgressDrawable().setColorFilter(0xFFFFFFFF,android.graphics.PorterDuff.Mode.SRC_IN);
            if(sb.getThumb()!=null) sb.getThumb().setColorFilter(0xFFFFFFFF,android.graphics.PorterDuff.Mode.SRC_IN);
        }catch(Throwable tt){}
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int pr,boolean fr){
                float val=min+pr*step;
                p.edit().putFloat(key,val).apply();
                lab.setText(name+"  "+fmt(val)+suffix);
                pushCfg(); refresh();
            }
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
        });
        parent.addView(lab); parent.addView(sb);
    }
    private static String fmt(float f){ return f==(int)f?String.valueOf((int)f):String.valueOf(f); }

    private static void addPick(LinearLayout parent,String label,final String[] opts,final String key){
        LinearLayout r=row();
        TextView t=txt(label,13,Color.WHITE,false);
        t.setLayoutParams(LW0);
        Button b=nbtn(opts[p.getInt(key,0)]);
        b.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                int nx=(p.getInt(key,0)+1)%opts.length;
                p.edit().putInt(key,nx).apply();
                ((Button)v).setText(opts[nx]);
                pushCfg(); refresh();
            }
        });
        r.addView(t); r.addView(b);
        parent.addView(r);
    }

    private static void refresh(){
        try{
            applyMenuOpacity();
            if(btn!=null){
                WindowManager.LayoutParams lp=(WindowManager.LayoutParams)btn.getLayoutParams();
                lp.width=dip(spF(K_BSIZE,42)); lp.height=dip(spF(K_BSIZE,42));
                if(btn.getParent()!=null) wm.updateViewLayout(btn,lp);
            }
            if(aimBtn!=null) refreshAimBtn((WindowManager.LayoutParams)aimBtn.getLayoutParams());
            if(esp!=null) esp.invalidate();
        }catch(Throwable t){}
    }

    private static void pushCfg(){
        if(!natOn) return;
        natCfg(
            p.getBoolean(K_ESP,false)?1:0,
            spF(K_DIST,120),
            p.getBoolean(K_LINES,false)?1:0,
            p.getBoolean(K_AIM,false)?1:0,
            spF(K_FOV,25),
            spF(K_SM,6),
            p.getInt(K_MODE,0)==0?1:0,
            p.getInt(K_HEAD,0)==0?1:0
        );
    }

    private static class EspCanvas extends View {
        Paint box,line;
        EspCanvas(Context c){
            super(c);
            box=new Paint(Paint.ANTI_ALIAS_FLAG);
            box.setStyle(Paint.Style.STROKE);
            box.setStrokeWidth(3);
            box.setColor(0xFFF04A44);
            line=new Paint(Paint.ANTI_ALIAS_FLAG);
            line.setStrokeWidth(2);
            line.setColor(0x88F04A44);
        }
        @Override protected void onDraw(Canvas cv){
            super.onDraw(cv);
            if(!natOn||act==null||!p.getBoolean(K_ESP,false)) return;
            float[] buf=new float[104];
            int n=natSnap(buf);
            if(n<=0){ postInvalidateDelayed(80); return; }
            float gw=buf[98], gh=buf[99];
            if(gw<=0||gh<=0){ postInvalidateDelayed(80); return; }
            float sx=getWidth()/gw, sy=getHeight()/gh;
            for(int i=0;i<n;i++){
                float cx=buf[i*4]*sx;
                float ytop=buf[i*4+2]*sy, ybot=buf[i*4+1]*sy;
                float hh=ybot-ytop; if(hh<2) hh=2;
                float ww=hh*0.42f;
                cv.drawRect(cx-ww/2,ytop,cx+ww/2,ybot,box);
                if(p.getBoolean(K_LINES,false))
                    cv.drawLine(getWidth()/2f,getHeight(),cx,ybot,line);
            }
            postInvalidateDelayed(60);
        }
    }

    private static class BtnDot extends View {
        boolean isAim; Paint fill,ring,label;
        BtnDot(Context c,boolean aim){
            super(c); isAim=aim;
            fill=new Paint(Paint.ANTI_ALIAS_FLAG);
            ring=new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(3);
            ring.setColor(isAim?0xFFF0B23F:0xFFFFFFFF);
            label=new Paint(Paint.ANTI_ALIAS_FLAG);
            label.setColor(isAim?0xFFF0B23F:0xFFFFFFFF);
            label.setTextSize(30);
            label.setTextAlign(Paint.Align.CENTER);
            label.setTypeface(Typeface.DEFAULT_BOLD);
        }
        @Override protected void onDraw(Canvas cv){
            int a=Math.min(255,(int)(255*spF(K_BTNOPC,55)/100f));
            fill.setColor(Color.argb(a,10,10,12));
            int w=getWidth(), h=getHeight(), r=Math.max(4,Math.min(w,h)/2-6);
            cv.drawCircle(w/2,h/2,r,fill);
            cv.drawCircle(w/2,h/2,r,ring);
            cv.drawText(isAim?"а":"м",w/2,h/2+11,label);
            if(isAim) postInvalidateDelayed(200);
        }
    }

    private static native int natStart();
    private static native int natCfg(int esp,float dist,int lines,int aim,float fov,float smooth,int auto_,int head);
    private static native int natKey(int down);
    private static native int natSnap(float[] out);
}
