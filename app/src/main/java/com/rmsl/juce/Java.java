package com.rmsl.juce;

import android.content.Context;

public final class Java {
    static {
        System.loadLibrary("aurora_engine");
    }

    private Java() {}

    public static native void initialiseJUCE(Context appContext);
}
