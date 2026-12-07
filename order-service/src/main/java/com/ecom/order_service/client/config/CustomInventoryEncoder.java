package com.ecom.order_service.client.config;

import java.lang.reflect.Type;
import java.util.HashMap;
import java.util.Map;

import com.ecom.order_service.dto.InventoryResponse;

import feign.RequestTemplate;
import feign.codec.Encoder;
import tools.jackson.databind.ObjectMapper;

public class CustomInventoryEncoder implements Encoder {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public void encode(Object object, Type bodyType, RequestTemplate template) {
        try {
            Object body = object;
            if (object instanceof InventoryResponse inventory) {
                Map<String, Object> map = new HashMap<>();
                map.put("productId", inventory.productId());
                map.put("stockQuantity", inventory.stockQuantity());
                map.put("reservedQuantity", inventory.reservedQuantity());
                body = map;
            }

            String json = objectMapper.writeValueAsString(body);
            template.body(json);
            template.header("Content-Type", "application/json");
        } catch (Exception e) {
            throw new RuntimeException("Failed to encode request body", e);
        }
    }
}