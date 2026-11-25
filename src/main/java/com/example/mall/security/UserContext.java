package com.example.mall.security;

public final class UserContext {
    private static final ThreadLocal<LoginUser> HOLDER = new ThreadLocal<>();
    private UserContext() { }
    public static void set(LoginUser user) { HOLDER.set(user); }
    public static LoginUser get() { return HOLDER.get(); }
    public static Long userId() { return get() == null ? null : get().id(); }
    public static void clear() { HOLDER.remove(); }
}
