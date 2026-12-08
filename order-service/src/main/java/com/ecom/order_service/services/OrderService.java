package com.ecom.order_service.services;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.order_service.client.InventoryClient;
import com.ecom.order_service.client.ProductClient;
import com.ecom.order_service.dto.AddOrderItemRequest;
import com.ecom.order_service.dto.InventoryReservationActionRequest;
import com.ecom.order_service.dto.InventoryReservationRequest;
import com.ecom.order_service.dto.OrderItemResponse;
import com.ecom.order_service.dto.OrderMapper;
import com.ecom.order_service.dto.OrderResponse;
import com.ecom.order_service.dto.RequestHasher;
import com.ecom.order_service.model.IdempotencyId;
import com.ecom.order_service.model.IdempotencyRecord;
import com.ecom.order_service.model.Order;
import com.ecom.order_service.model.OrderItem;
import com.ecom.order_service.model.OrderStatus;
import com.ecom.order_service.repository.IdempotencyRepository;
import com.ecom.order_service.repository.OrderItemRepository;
import com.ecom.order_service.repository.OrderRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class OrderService {

    private final OrderRepository orderRepository;
    private final InventoryClient inventoryClient;
    private final ProductClient productClient;
    private final OrderItemRepository orderItemRepository;
    private final OrderMapper orderMapper;
    private final RequestHasher requestHasher;
    private final IdempotencyRepository idempotencyRepository;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate template;

    public OrderService(InventoryClient inventoryClient, ProductClient productClient,
            OrderRepository orderRepository, OrderItemRepository orderItemRepository, OrderMapper orderMapper,
            RequestHasher requestHasher, ObjectMapper objectMapper, IdempotencyRepository idempotencyRepository,
            TransactionTemplate template) {
        this.inventoryClient = inventoryClient;
        this.productClient = productClient;
        this.orderRepository = orderRepository;
        this.orderItemRepository = orderItemRepository;
        this.orderMapper = orderMapper;
        this.requestHasher = requestHasher;
        this.objectMapper = objectMapper;
        this.idempotencyRepository = idempotencyRepository;
        this.template = template;
    }

    public String placeOrder(Long productId, String idempotencyKey) {
        OrderResponse order = createOrder(idempotencyKey + "-create");
        addOrderItem(order.id(), new AddOrderItemRequest(productId, 1), idempotencyKey + "-add-item");
        updateOrderStatus(order.id(), OrderStatus.COMPLETED);
        return "Order Placed Successfully";
    }

    public OrderResponse createOrder(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }

        String currentHash = requestHasher.hash(Map.of());
        OrderResponse cachedResponse = claimOrFetch(idempotencyKey, "CREATE_ORDER", currentHash, OrderResponse.class);
        if (cachedResponse != null) {
            return cachedResponse;
        }

        try {
            return template.execute(status -> {
                Order order = new Order();
                order.setStatus(OrderStatus.PENDING);
                order.setTotalAmount(BigDecimal.ZERO);
                Order savedOrder = orderRepository.save(order);

                OrderResponse responseDto = orderMapper.toOrderResponse(savedOrder, List.of());

                IdempotencyId keyId = new IdempotencyId(idempotencyKey, "CREATE_ORDER");
                IdempotencyRecord record = idempotencyRepository.findById(keyId)
                        .orElseThrow(() -> new IllegalStateException("Idempotency record missing"));

                record.setStatus(IdempotencyRecord.Status.COMPLETED);
                record.setResponseStatus(201);
                record.setResponseBody(serialize(responseDto));
                idempotencyRepository.save(record);

                return responseDto;
            });
        } catch (Exception e) {
            template.executeWithoutResult(
                    status -> idempotencyRepository.deleteById(new IdempotencyId(idempotencyKey, "CREATE_ORDER")));
            throw e;
        }
    }

    private <T> T claimOrFetch(String key, String operationType, String currentHash, Class<T> responseType) {
        IdempotencyId keyId = new IdempotencyId(key, operationType);
        try {
            template.executeWithoutResult(status -> {
                IdempotencyRecord record = new IdempotencyRecord();
                record.setId(keyId);
                record.setRequestHash(currentHash);
                record.setStatus(IdempotencyRecord.Status.IN_PROGRESS);
                idempotencyRepository.saveAndFlush(record);
            });
            return null; // Lock claimed
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            IdempotencyRecord existing = idempotencyRepository.findById(keyId)
                    .orElseThrow(() -> new IllegalStateException("Concurrent record disappeared"));

            if (!existing.getRequestHash().equals(currentHash)) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT,
                        "Idempotency key reused with a different request payload");
            }
            if (existing.getStatus() == IdempotencyRecord.Status.IN_PROGRESS) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.TOO_EARLY,
                        "Request is still being processed");
            }
            return deserialize(existing.getResponseBody(), responseType);
        }
    }

    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize response", e);
        }
    }

    private <T> T deserialize(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Failed to deserialize cached response", e);
        }
    }

    public OrderItemResponse addOrderItem(Long orderId, AddOrderItemRequest request, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }
        if (request.productId() == null) {
            throw new IllegalArgumentException("Product id is required");
        }
        if (request.quantity() <= 0) {
            throw new IllegalArgumentException("Quantity must be greater than zero");
        }

        String currentHash = requestHasher.hash(Map.of(
                "orderId", orderId,
                "productId", request.productId(),
                "quantity", request.quantity()));

        OrderItemResponse cachedResponse = claimOrFetch(
                idempotencyKey, "ADD_ITEM", currentHash, OrderItemResponse.class);
        if (cachedResponse != null) {
            return cachedResponse;
        }

        Long createdItemId = null;
        try {
            Order order = orderRepository.findById(orderId)
                    .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));

            if (order.getStatus() != OrderStatus.PENDING) {
                throw new IllegalStateException("Cannot add items to an order with status: " + order.getStatus());
            }

            var product = productClient.getProductById(request.productId());
            if (product.productPrice() == null || product.productPrice() < 0) {
                throw new IllegalStateException("Product has an invalid price: " + request.productId());
            }

            OrderItem savedItem = template.execute(status -> {
                OrderItem orderItem = new OrderItem();
                orderItem.setOrderId(orderId);
                orderItem.setProductId(request.productId());
                orderItem.setQuantity(request.quantity());
                orderItem.setPriceAtPurchase(BigDecimal.valueOf(product.productPrice()));
                OrderItem saved = orderItemRepository.save(orderItem);

                recalculateTotalAmount(orderId);
                return saved;
            });

            if (savedItem == null) {
                throw new IllegalStateException("Failed to persist order item");
            }
            createdItemId = savedItem.getId();

            String downStreamKey = "order-" + orderId + "-item-" + idempotencyKey;
            inventoryClient.reserveOrderItem(
                    downStreamKey,
                    request.productId(),
                    new InventoryReservationRequest(orderId, savedItem.getId(), request.quantity()));

            OrderItemResponse responseDto = orderMapper.toOrderItemResponse(savedItem);
            template.executeWithoutResult(status -> {
                IdempotencyId keyId = new IdempotencyId(idempotencyKey, "ADD_ITEM");
                IdempotencyRecord record = idempotencyRepository.findById(keyId)
                        .orElseThrow(() -> new IllegalStateException("Idempotency record missing"));

                record.setStatus(IdempotencyRecord.Status.COMPLETED);
                record.setResponseStatus(201);
                record.setResponseBody(serialize(responseDto));
                idempotencyRepository.save(record);
            });

            return responseDto;
        } catch (Exception e) {
            final Long itemIdToRollback = createdItemId;
            template.executeWithoutResult(status -> {
                if (itemIdToRollback != null) {
                    orderItemRepository.deleteById(itemIdToRollback);
                    recalculateTotalAmount(orderId);
                }
                idempotencyRepository.deleteById(new IdempotencyId(idempotencyKey, "ADD_ITEM"));
            });
            throw e;
        }
    }

    @Transactional
    public String updateOrderStatus(Long orderId, OrderStatus newStatus) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));

        if (newStatus == null || (newStatus != OrderStatus.COMPLETED && newStatus != OrderStatus.FAILED)) {
            throw new IllegalArgumentException("A pending order can only be completed or failed");
        }
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new IllegalStateException("Cannot change order status from " + order.getStatus());
        }

        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);
        if (newStatus == OrderStatus.COMPLETED && items.isEmpty()) {
            throw new IllegalStateException("Cannot complete an order without items");
        }

        for (OrderItem item : items) {
            InventoryReservationActionRequest request = new InventoryReservationActionRequest(
                    orderId, item.getId());
            if (newStatus == OrderStatus.COMPLETED) {
                inventoryClient.commitOrderItem(request);
            } else {
                inventoryClient.releaseOrderItem(request);
            }
        }

        order.setStatus(newStatus);
        orderRepository.save(order);
        return "Status has been changed to " + newStatus;
    }

    public OrderResponse getOrder(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));
        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);

        List<OrderItemResponse> itemResponses = items.stream()
                .map(orderMapper::toOrderItemResponse)
                .toList();

        return orderMapper.toOrderResponse(order, itemResponses);
    }

    public void recalculateTotalAmount(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));
        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);
        BigDecimal total = items.stream()
                .map(i -> i.getPriceAtPurchase().multiply(BigDecimal.valueOf(i.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        order.setTotalAmount(total);
        orderRepository.save(order);
    }
}
