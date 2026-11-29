package com.dsh.whalepet;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 逐帧素材：assets/<anim>/NN.png，一帧 100 ms。 */
public final class Frames {
    public static final String IDLE = "idle";
    public static final String WALK = "walk";
    public static final String THINKING = "thinking";
    public static final String SLEEP = "sleep";

    private final Map<String, List<Bitmap>> animes = new LinkedHashMap<>();

    public Frames(AssetManager assets) throws IOException {
        for (String anim : new String[] {IDLE, WALK, THINKING, SLEEP}) {
            List<Bitmap> list = new ArrayList<>();
            String[] names = assets.list(anim);
            if (names == null) throw new IOException("缺少动画目录 " + anim);
            Arrays.sort(names);
            for (String name : names) {
                if (!name.toLowerCase().endsWith(".png")) continue;
                Bitmap bitmap = BitmapFactory.decodeStream(assets.open(anim + "/" + name));
                if (bitmap != null) list.add(bitmap);
            }
            if (list.isEmpty()) throw new IOException("动画目录是空的 " + anim);
            animes.put(anim, list);
        }
    }

    public List<Bitmap> get(String anim) {
        List<Bitmap> list = animes.get(anim);
        return list != null ? list : animes.get(IDLE);
    }

    public Bitmap at(String anim, int index) {
        List<Bitmap> list = get(anim);
        return list.get(((index % list.size()) + list.size()) % list.size());
    }
}
