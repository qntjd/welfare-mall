package com.example.mall.pg;


public class PgTimeoutException extends RuntimeException {

    public PgTimeoutException(String message) {
        super(message);
    }
}
