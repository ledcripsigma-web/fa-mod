package com.fa.mod;

import android.content.Context;

/** вызывается из патченного smali UnityPlayer'а */
public class Hook {
    public static void init(Context ctx){
        try{ MEntry.start(ctx); }catch(Throwable t){}
    }
}
