package com.finscope.company;

public class UnknownTickerException extends RuntimeException {
    public UnknownTickerException(String ticker) {
        super("No company found for ticker " + ticker + ". Search by name to find the right one.");
    }
}
