package org.classecho.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.View;
import android.widget.*;

final class Ui {
    static final int INK=0xfffcfaff, MUTED=0xffeee8ff, PAPER=0xff4931ce,
        TEAL=0xfff2eaff, MINT=0xffe0e8fc, LINE=0x88ffffff, CORAL=0xffffccdc;
    static int dp(Context c,float n) { return Math.round(n*c.getResources().getDisplayMetrics().density); }
    static GradientDrawable shape(int color,int radius) { GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(radius); return d; }
    static android.graphics.Typeface font(boolean bold) { return Typeface.create(bold?"sans-serif-medium":"sans-serif",Typeface.NORMAL); }
    static Drawable glass(Context c,boolean dark,boolean accent,int radius) { return new Glass(dp(c,radius),dark,accent); }
    static void surface(View view,boolean dark,int radius) {
        Context c=view.getContext();view.setBackground(glass(c,dark,false,radius));view.setElevation(dp(c,dark?4:1));
        view.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
        if(android.os.Build.VERSION.SDK_INT>=28) {view.setOutlineAmbientShadowColor(0x22394170);view.setOutlineSpotShadowColor(0x30394170);}
    }
    static LinearLayout card(Context c,LinearLayout parent,int color) {
        LinearLayout box=new LinearLayout(c);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(c,20),dp(c,18),dp(c,20),dp(c,20));
        surface(box,color==INK,28);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(c,18);parent.addView(box,lp);return box;
    }
    static void button(Button b,String icon,boolean primary,boolean danger) {
        Context c=b.getContext();b.setStateListAnimator(null);b.setElevation(dp(c,primary?3:0));b.setAllCaps(false);b.setTypeface(font(true));b.setTextSize(15);b.setGravity(android.view.Gravity.CENTER_VERTICAL|android.view.Gravity.START);
        b.setPadding(dp(c,18),dp(c,13),dp(c,18),dp(c,13));b.setMinHeight(dp(c,54));b.setMinimumHeight(dp(c,54));
        int fg=danger?CORAL:primary?0xff5633df:INK;
        StateListDrawable states=new StateListDrawable();states.addState(new int[]{-android.R.attr.state_enabled},glass(c,false,false,19));
        Drawable normal=glass(c,false,primary,19);
        if(danger) {GradientDrawable tint=shape(0x25ff7990,dp(c,19));normal=new LayerDrawable(new Drawable[]{normal,tint});}
        states.addState(new int[]{},new RippleDrawable(ColorStateList.valueOf(primary?0x44ffffff:0x22495bd0),normal,shape(Color.WHITE,dp(c,19))));b.setBackground(states);
        b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xffbbb0de,fg}));
        Icon symbol=new Icon(c,icon,fg);symbol.setAlpha(b.isEnabled()?255:120);b.setCompoundDrawablesWithIntrinsicBounds(symbol,null,null,null);b.setCompoundDrawablePadding(dp(c,12));
    }
    /** One cached scene and its blurred copy; no continuous rendering during inference. */
    static final class Wallpaper extends Drawable {
        static Bitmap scene,frost;static int width,height,originX,originY;
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        protected void onBoundsChange(Rect b) {
            if(scene!=null && width==b.width() && height==b.height())return;
            width=b.width();height=b.height();if(width<1 || height<1)return;
            int w=Math.max(1,width/2),h=Math.max(1,height/2);
            scene=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);Canvas c=new Canvas(scene);c.scale(w/400f,h/850f);
            p.setShader(new LinearGradient(0,0,400,850,new int[]{0xff4931d0,0xff4a2bd5,0xff3322a1},null,Shader.TileMode.CLAMP));c.drawRect(0,0,400,850,p);
            ribbon(c,new float[]{-90,280,50,65,375,70,485,360},42,new int[]{0xff8d50ee,0xfff2b8dd,0xff7351f3});
            ribbon(c,new float[]{-60,475,180,215,390,310,465,525},58,new int[]{0xffe65c8d,0xffffd27a,0xffffb84f});
            ribbon(c,new float[]{-30,780,30,400,330,780,440,580},64,new int[]{0xff3525aa,0xff9365f5,0xff4424c6});
            ribbon(c,new float[]{-80,655,120,860,420,465,460,760},28,new int[]{0xfff37994,0xffffd791,0xffb56ce6});
            p.setShader(null);p.setStyle(Paint.Style.FILL);
            frost=scene.copy(Bitmap.Config.ARGB_8888,true);
            int[] pixels=new int[w*h];frost.getPixels(pixels,0,w,0,0,w,h);
            for(int pass=0;pass<3;pass++){blur(pixels,w,h,12,true);blur(pixels,w,h,12,false);}
            frost.setPixels(pixels,0,w,0,0,w,h);
        }
        private void ribbon(Canvas c,float[] v,float stroke,int[] colors) {
            Path path=new Path();path.moveTo(v[0],v[1]);path.cubicTo(v[2],v[3],v[4],v[5],v[6],v[7]);
            p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeWidth(stroke+8);p.setShader(null);p.setColor(0x30301a80);c.drawPath(path,p);
            p.setStrokeWidth(stroke);p.setAlpha(255);p.setShader(new LinearGradient(0,v[1]-stroke,160,v[1]+stroke,colors,null,Shader.TileMode.MIRROR));c.drawPath(path,p);
            p.setStrokeWidth(1.2f);p.setShader(null);p.setColor(0x55ffffff);c.save();c.translate(0,-stroke*.43f);c.drawPath(path,p);c.restore();p.setStyle(Paint.Style.FILL);
        }
        private static void blur(int[] pixels,int w,int h,int radius,boolean horizontal) {
            int[] result=new int[pixels.length];int lines=horizontal?h:w,length=horizontal?w:h;
            for(int line=0;line<lines;line++) {
                int red=0,green=0,blue=0;
                for(int j=-radius;j<=radius;j++){int k=Math.max(0,Math.min(length-1,j)),color=pixels[horizontal?line*w+k:k*w+line];red+=(color>>16)&255;green+=(color>>8)&255;blue+=color&255;}
                for(int i=0;i<length;i++) {
                    result[horizontal?line*w+i:i*w+line]=0xff000000|(red/(radius*2+1)<<16)|(green/(radius*2+1)<<8)|blue/(radius*2+1);
                    int left=Math.max(0,i-radius),right=Math.min(length-1,i+radius+1);
                    int x=pixels[horizontal?line*w+left:left*w+line],y=pixels[horizontal?line*w+right:right*w+line];
                    red+=((y>>16)&255)-((x>>16)&255);green+=((y>>8)&255)-((x>>8)&255);blue+=(y&255)-(x&255);
                }
            }System.arraycopy(result,0,pixels,0,pixels.length);
        }
        public void draw(Canvas c){if(scene!=null){if(getCallback() instanceof View){int[] at=new int[2];((View)getCallback()).getLocationInWindow(at);originX=at[0];originY=at[1];}p.setShader(null);p.setColor(Color.WHITE);c.drawBitmap(scene,null,getBounds(),p);}}
        public void setAlpha(int a){}public void setColorFilter(ColorFilter f){}public int getOpacity(){return PixelFormat.OPAQUE;}
    }
    /** Samples the blurred wallpaper behind each panel, including on Android 8. */
    static final class Glass extends Drawable {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);final RectF rect=new RectF();
        final Path clip=new Path();final int[] location=new int[2];
        final float radius;final boolean dark,accent;Shader fill,rim;int alpha=255;
        Glass(float radius,boolean dark,boolean accent){this.radius=radius;this.dark=dark;this.accent=accent;}
        protected void onBoundsChange(Rect b){rect.set(b);rect.inset(1,1);clip.reset();clip.addRoundRect(rect,radius,radius,Path.Direction.CW);
            fill=new LinearGradient(rect.left,rect.top,rect.right,rect.bottom,accent?new int[]{0xfffefbff,0xffeee8ff}:dark?new int[]{0x40ffffff,0x18c9b9ff}:new int[]{0x58ffffff,0x28e5d8ff},null,Shader.TileMode.CLAMP);
            rim=new LinearGradient(rect.left,rect.top,rect.right,rect.bottom,new int[]{0xf0ffffff,0x70ffffff,0x40e5d0ff,0xb0ffffff},null,Shader.TileMode.CLAMP);
        }
        private View owner(){Drawable.Callback callback=getCallback();for(int n=0;n<8 && callback instanceof Drawable;n++)callback=((Drawable)callback).getCallback();return callback instanceof View?(View)callback:null;}
        public void draw(Canvas c){
            paint.setAlpha(alpha);paint.setStyle(Paint.Style.FILL);paint.setShader(null);
            View view=owner();
            if(!accent && view!=null && Wallpaper.frost!=null){view.getLocationInWindow(location);float x=location[0]-Wallpaper.originX,y=location[1]-Wallpaper.originY;
                c.save();c.clipPath(clip);c.drawBitmap(Wallpaper.frost,null,new RectF(-x,-y,Wallpaper.width-x,Wallpaper.height-y),paint);c.restore();}
            paint.setShader(fill);c.drawRoundRect(rect,radius,radius,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1, radius/24));paint.setShader(rim);c.drawRoundRect(rect,radius,radius,paint);paint.setShader(null);paint.setStyle(Paint.Style.FILL);
        }
        public void getOutline(Outline o){o.setRoundRect(getBounds(),radius);o.setAlpha(.25f);}
        public void setAlpha(int a){alpha=a;invalidateSelf();}public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    static final class Icon extends Drawable {
        final Paint p=new Paint(3); final String name; final int size,normalColor;
        Icon(Context c,String name,int color) { this.name=name;normalColor=color; size=dp(c,22); p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.8f); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); }
        public boolean isStateful(){return true;}
        protected boolean onStateChange(int[] state){boolean enabled=false;for(int value:state)if(value==android.R.attr.state_enabled)enabled=true;int color=enabled?normalColor:0xffc3b8e6;if(p.getColor()==color)return false;p.setColor(color);invalidateSelf();return true;}
        public int getIntrinsicWidth(){return size;} public int getIntrinsicHeight(){return size;}
        public void setAlpha(int a){p.setAlpha(a);} public void setColorFilter(ColorFilter f){p.setColorFilter(f);} public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        public void draw(Canvas c) { c.save(); c.translate(getBounds().left,getBounds().top); c.scale(getBounds().width()/24f,getBounds().height()/24f);
            Path path=new Path();
            switch(name) {
                case "edit":path.moveTo(4,16);path.lineTo(16,4);path.lineTo(20,8);path.lineTo(8,20);path.lineTo(4,20);path.close();c.drawPath(path,p);c.drawLine(14,6,18,10,p);break;
                case "class": c.drawCircle(9,7,3,p);c.drawCircle(18,8,2,p);c.drawArc(3,12,15,24,180,180,false,p);c.drawArc(14,13,22,22,230,130,false,p);break;
                case "mic": c.drawRoundRect(9,3,15,14,3,3,p); c.drawArc(6,7,18,18,0,180,false,p); c.drawLine(12,18,12,22,p); c.drawLine(8,22,16,22,p); break;
                case "book": c.drawRoundRect(4,3,20,21,2,2,p); c.drawLine(8,3,8,21,p); c.drawLine(11,8,16,8,p); c.drawLine(11,12,16,12,p); break;
                case "bell": path.moveTo(5,17);path.lineTo(7,14);path.lineTo(7,9);path.cubicTo(7,2,17,2,17,9);path.lineTo(17,14);path.lineTo(19,17);path.close(); c.drawPath(path,p);c.drawArc(10,18,14,22,0,180,false,p);break;
                case "chip": c.drawRoundRect(6,6,18,18,2,2,p); c.drawRect(10,10,14,14,p);for(int n=8;n<=16;n+=4){c.drawLine(n,2,n,6,p);c.drawLine(n,18,n,22,p);c.drawLine(2,n,6,n,p);c.drawLine(18,n,22,n,p);}break;
                case "pause":c.drawLine(9,5,9,19,p);c.drawLine(15,5,15,19,p);break;
                case "stop":c.drawRoundRect(5,5,19,19,3,3,p);break;
                case "check":path.moveTo(5,12);path.lineTo(10,17);path.lineTo(20,6);c.drawPath(path,p);break;
                case "trash":c.drawLine(4,6,20,6,p);c.drawRoundRect(7,6,17,21,2,2,p);c.drawLine(9,3,15,3,p);c.drawLine(10,10,10,17,p);c.drawLine(14,10,14,17,p);break;
                case "back":path.moveTo(14,5);path.lineTo(7,12);path.lineTo(14,19);c.drawPath(path,p);c.drawLine(7,12,21,12,p);break;
                case "share":c.drawCircle(6,12,3,p);c.drawCircle(18,5,3,p);c.drawCircle(18,19,3,p);c.drawLine(9,10,15,6,p);c.drawLine(9,14,15,18,p);break;
                case "play":path.moveTo(7,4);path.lineTo(20,12);path.lineTo(7,20);path.close();c.drawPath(path,p);break;
                default: path.moveTo(12,2);path.lineTo(14,9);path.lineTo(21,12);path.lineTo(14,15);path.lineTo(12,22);path.lineTo(10,15);path.lineTo(3,12);path.lineTo(10,9);path.close();c.drawPath(path,p);
            } c.restore();
        }
    }
    static final class Wave extends View {
        final Paint p=new Paint(3);
        Wave(Context c){super(c);setContentDescription("Audio waveform illustration");}
        protected void onDraw(Canvas c){super.onDraw(c);int[] h={8,14,24,12,34,46,27,58,38,70,48,30,62,42,76,54,34,64,40,26,48,30,18,36,22,12,20,8};float step=getWidth()/(float)h.length;
            p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeWidth(Math.max(3,step*.36f));for(int i=0;i<h.length;i++){p.setColor(i%5==0?0xffd9c7ff:0xff9fe7f3);float height=h[i]/80f*getHeight();c.drawLine(step*(i+.5f),(getHeight()-height)/2,step*(i+.5f),(getHeight()+height)/2,p);}}
    }
}
