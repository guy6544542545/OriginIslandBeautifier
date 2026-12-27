package de.robv.android.xposed;

import java.lang.reflect.Member;

/**
 * Declarations of the legacy hook callback that ZeroXWare compiles against. The project links it
 * as compileOnly: the hooking framework supplies the real class in each hooked process.
 * Only members that the module touches are declared here.
 */
public class XC_MethodHook {
    public XC_MethodHook() { }
    public XC_MethodHook(int priority) { }

    protected void beforeHookedMethod(MethodHookParam param) throws Throwable { }
    protected void afterHookedMethod(MethodHookParam param) throws Throwable { }

    /** Arguments, receiver and outcome of one hooked call. */
    public static class MethodHookParam {
        public Member method;
        public Object thisObject;
        public Object[] args;

        public Object getResult() { throw new UnsupportedOperationException(); }
        public void setResult(Object value) { throw new UnsupportedOperationException(); }
        public Throwable getThrowable() { throw new UnsupportedOperationException(); }
        public void setThrowable(Throwable value) { throw new UnsupportedOperationException(); }
        public boolean hasThrowable() { throw new UnsupportedOperationException(); }
    }

    /** Handle returned by registration; removes the hook again. */
    public class Unhook {
        public void unhook() { throw new UnsupportedOperationException(); }
    }
}
