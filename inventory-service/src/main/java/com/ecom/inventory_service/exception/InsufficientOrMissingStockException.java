package com.ecom.inventory_service.exception;

public class InsufficientOrMissingStockException extends Exception {

    public InsufficientOrMissingStockException(Long productId, int quantity) {
        super("Insufficient available stock or inventory missing for productId " + productId
                + "; requested quantity " + quantity);
    }
}
