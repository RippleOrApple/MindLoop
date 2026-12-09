package com.interview.prep.common;
public record Result<T>(int code, String message, T data) {
    /** 包装成功的业务结果。 */
    public static <T> Result<T> ok(T data) { return new Result<>(0,"成功",data); }
}
