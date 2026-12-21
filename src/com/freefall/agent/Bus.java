package com.freefall.agent;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;

/** Simple in-process message bus between the agent thread and the UI. */
public class Bus {
    public static final int USER = 0, THOUGHT = 1, ACTION = 2, ANSWER = 3, ERROR = 4, INFO = 5, IMAGE = 6;

    public static class Msg {
        public int kind;
        public String text;
        public Bitmap img;
    }

    public interface Listener {
        void onMsg(Msg m);
        void onState();
    }

    static final ArrayList<Msg> log = new ArrayList<Msg>();
    static final ArrayList<Listener> listeners = new ArrayList<Listener>();
    static final Handler main = new Handler(Looper.getMainLooper());

    public static void post(final int kind, final String text) {
        post(kind, text, null);
    }

    public static void post(final int kind, final String text, final Bitmap img) {
        main.post(new Runnable() {
            @Override
            public void run() {
                Msg m = new Msg();
                m.kind = kind;
                m.text = text;
                m.img = img;
                log.add(m);
                while (log.size() > 400) log.remove(0);
                for (Listener l : new ArrayList<Listener>(listeners)) l.onMsg(m);
            }
        });
    }

    public static void state() {
        main.post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : new ArrayList<Listener>(listeners)) l.onState();
            }
        });
    }

    public static void add(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public static void remove(Listener l) {
        listeners.remove(l);
    }

    public static void clear() {
        log.clear();
    }
}
