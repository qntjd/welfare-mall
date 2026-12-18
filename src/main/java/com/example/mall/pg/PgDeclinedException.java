package com.example.mall.pg;


public class PgDeclinedException extends RuntimeException {

    private final String code;

    public PgDeclinedException(String code) {
        super("PG declined: " + code);
        this.code = code;
    }

    public String getCode() {
        return code;
    }
}
