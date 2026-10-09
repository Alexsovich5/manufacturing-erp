package com.example.erp.inventory;

/**
 * Thrown when a stock change would make on-hand, reserved or available stock negative, or
 * when the requested quantity is not positive. Nothing is written when it is thrown.
 */
public class InsufficientStockException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    public InsufficientStockException(String message) {
        super(message);
    }
}
