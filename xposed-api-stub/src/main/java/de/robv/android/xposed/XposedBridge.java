package de.robv.android.xposed;

import java.lang.reflect.Member;
import java.util.Set;

/** Registration and logging entry points used by ZeroXWare; provided by the framework at runtime. */
public final class XposedBridge {
    private XposedBridge() { }

    public static void log(String message) { throw new UnsupportedOperationException(); }
    public static void log(Throwable error) { throw new UnsupportedOperationException(); }

    public static XC_MethodHook.Unhook hookMethod(Member target, XC_MethodHook callback) {
        throw new UnsupportedOperationException();
    }

    public static Set<XC_MethodHook.Unhook> hookAllMethods(Class<?> type, String name, XC_MethodHook callback) {
        throw new UnsupportedOperationException();
    }

    public static Set<XC_MethodHook.Unhook> hookAllConstructors(Class<?> type, XC_MethodHook callback) {
        throw new UnsupportedOperationException();
    }
}
