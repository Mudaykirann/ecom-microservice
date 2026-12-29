package com.ecom.order_service.services;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ecom.order_service.client.InventoryClient;
import com.ecom.order_service.client.ProductClient;
import com.ecom.order_service.dto.AddOrderItemRequest;
import com.ecom.order_service.dto.InventoryReservationActionRequest;
import com.ecom.order_service.dto.InventoryReservationQuantityRequest;
import com.ecom.order_service.dto.InventoryReservationRequest;
import com.ecom.order_service.dto.OrderItemResponse;
import com.ecom.order_service.dto.OrderMapper;
import com.ecom.order_service.dto.OrderPageResponse;
import com.ecom.order_service.dto.OrderResponse;
import com.ecom.order_service.dto.RequestHasher;
import com.ecom.order_service.dto.UpdateOrderItemRequest;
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

    public String placeOrder(Long productId, String idempotencyKey, String ownerSubject) {
        String subject = requireSubject(ownerSubject);
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }
        OrderResponse order = createOrder(idempotencyKey + "-create", subject);
        addOrderItem(order.id(), new AddOrderItemRequest(productId, 1), idempotencyKey + "-add-item", subject);
        updateOrderStatus(order.id(), OrderStatus.COMPLETED, subject);
        return "Order Placed Successfully";
    }

    // public OrderResponse createOrder(String idempotencyKey,String ownerSubject) {
    // if (idempotencyKey == null || idempotencyKey.isBlank()) {
    // throw new IllegalArgumentException("Idempotency-Key header is required");
    // }

    // String currentHash = requestHasher.hash(Map.of());
    // OrderResponse cachedResponse = claimOrFetch(idempotencyKey, "CREATE_ORDER",
    // currentHash, OrderResponse.class);
    // if (cachedResponse != null) {
    // return cachedResponse;
    // }

    // try {
    // return template.execute(status -> {
    // Order order = new Order();
    // order.setStatus(OrderStatus.PENDING);
    // order.setTotalAmount(BigDecimal.ZERO);

    // Order savedOrder = orderRepository.save(order);

    // OrderResponse responseDto = orderMapper.toOrderResponse(savedOrder,
    // List.of());

    // IdempotencyId keyId = new IdempotencyId(idempotencyKey, "CREATE_ORDER");
    // IdempotencyRecord record = idempotencyRepository.findById(keyId)
    // .orElseThrow(() -> new IllegalStateException("Idempotency record missing"));

    // record.setStatus(IdempotencyRecord.Status.COMPLETED);
    // record.setResponseStatus(201);
    // record.setResponseBody(serialize(responseDto));
    // idempotencyRepository.save(record);

    // return responseDto;
    // });
    // } catch (Exception e) {
    // template.executeWithoutResult(
    // status -> idempotencyRepository.deleteById(new IdempotencyId(idempotencyKey,
    // "CREATE_ORDER")));
    // throw e;
    // }
    // }

    public OrderResponse createOrder(String idempotencyKey, String ownerSubject) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }
        String subject = requireSubject(ownerSubject);

        String currentHash = requestHasher.hash(Map.of("ownerSubject", subject));
        OrderResponse cachedResponse = claimOrFetch(idempotencyKey, "CREATE_ORDER", currentHash, OrderResponse.class);
        if (cachedResponse != null) {
            return cachedResponse;
        }

        try {
            return template.execute(status -> {
                Order order = new Order();
                order.setStatus(OrderStatus.PENDING);
                order.setTotalAmount(BigDecimal.ZERO);
                order.setOwnerSubject(subject);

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
            clearIdempotencyRecord(idempotencyKey, "CREATE_ORDER");
            throw e;
        }
    }

    private <T> T claimOrFetch(String key, String operationType, String currentHash, Class<T> responseType) {
        IdempotencyId keyId = new IdempotencyId(key, operationType);
        Integer inserted = template
                .execute(status -> idempotencyRepository.insertIfAbsent(key, operationType, currentHash));
        if (inserted == null) {
            throw new IllegalStateException("Failed to claim idempotency key");
        }
        if (inserted == 1) {
            return null; // Lock claimed
        }
        if (inserted != 0) {
            throw new IllegalStateException("Unexpected result while claiming idempotency key");
        }

        IdempotencyRecord existing = idempotencyRepository.findById(keyId)
                .orElseThrow(() -> new IllegalStateException("Concurrent idempotency record disappeared"));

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

    public OrderItemResponse addOrderItem(Long orderId, AddOrderItemRequest request, String idempotencyKey,
            String subject) {
        String ownerSubject = requireSubject(subject);
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }
        if (request == null) {
            throw new IllegalArgumentException("Order item is required");
        }
        if (request.productId() == null) {
            throw new IllegalArgumentException("Product id is required");
        }
        if (request.quantity() == null || request.quantity() <= 0) {
            throw new IllegalArgumentException("Quantity must be greater than zero");
        }

        Order ownedOrder = orderRepository.findByIdAndOwnerSubject(orderId, ownerSubject)
                .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));

        if (ownedOrder.getStatus() != OrderStatus.PENDING) {
            throw new IllegalStateException("Cannot add items to an order with status: " + ownedOrder.getStatus());
        }

        String currentHash = requestHasher.hash(Map.of(
                "orderId", orderId,
                "ownerSubject", ownerSubject,
                "productId", request.productId(),
                "quantity", request.quantity()));

        OrderItemResponse cachedResponse = claimOrFetch(
                idempotencyKey, "ADD_ITEM", currentHash, OrderItemResponse.class);
        if (cachedResponse != null) {
            return cachedResponse;
        }

        Long createdItemId = null;
        try {
            var product = productClient.getProductById(request.productId());
            if (product.productPrice() == null || product.productPrice() < 0) {
                throw new IllegalStateException("Product has an invalid price: " + request.productId());
            }

            OrderItem savedItem = template.execute(status -> {
                Order order = orderRepository.findByIdAndOwnerSubjectForUpdate(orderId, ownerSubject)
                        .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));
                requirePendingOrder(order);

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

    public OrderPageResponse listOrders(int page, int size, OrderStatus status, String subject) {
        String ownerSubject = requireSubject(subject);
        if (page < 0) {
            throw new IllegalArgumentException("Page must not be negative");
        }
        if (size < 1 || size > 100) {
            throw new IllegalArgumentException("Page size must be between 1 and 100");
        }

        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id"));
        Page<Order> result = status == null
                ? orderRepository.findByOwnerSubject(ownerSubject, pageable)
                : orderRepository.findByOwnerSubjectAndStatus(ownerSubject, status, pageable);
        List<Long> orderIds = result.getContent().stream().map(Order::getId).toList();
        List<OrderItem> items = orderIds.isEmpty()
                ? List.of()
                : orderItemRepository.findByOrderIdIn(orderIds);
        Map<Long, List<OrderItemResponse>> itemsByOrder = items
                .stream()
                .collect(Collectors.groupingBy(
                        OrderItem::getOrderId,
                        Collectors.mapping(orderMapper::toOrderItemResponse, Collectors.toList())));
        List<OrderResponse> orders = result.getContent().stream()
                .map(order -> orderMapper.toOrderResponse(
                        order, itemsByOrder.getOrDefault(order.getId(), List.of())))
                .toList();

        return new OrderPageResponse(
                orders,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages());
    }

    public OrderItemResponse updateOrderItem(
            Long orderId, Long itemId, UpdateOrderItemRequest request, String idempotencyKey, String subject) {
        String ownerSubject = requireSubject(subject);
        validateItemChangeRequest(orderId, itemId, idempotencyKey);
        if (request == null) {
            throw new IllegalArgumentException("Order item quantity is required");
        }
        if (request.quantity() <= 0) {
            throw new IllegalArgumentException("Quantity must be greater than zero");
        }
        Order ownedOrder = orderRepository.findByIdAndOwnerSubject(orderId, ownerSubject)
                .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));

        requirePendingOrder(ownedOrder);

        String requestHash = requestHasher.hash(Map.of(
                "orderId", orderId,
                "itemId", itemId,
                "ownerSubject", ownerSubject,
                "quantity", request.quantity()));
        OrderItemResponse cachedResponse = claimOrFetch(
                idempotencyKey, "UPDATE_ITEM", requestHash, OrderItemResponse.class);
        if (cachedResponse != null) {
            return cachedResponse;
        }

        try {
            OrderItemResponse response = template.execute(status -> {
                Order order = orderRepository.findByIdAndOwnerSubjectForUpdate(orderId, ownerSubject)
                        .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));
                requirePendingOrder(order);
                OrderItem item = orderItemRepository.findByIdAndOrderId(itemId, orderId)
                        .orElseThrow(() -> new NoSuchElementException(
                                "Order item not found with id: " + itemId + " for order: " + orderId));

                String downstreamKey = downstreamItemOperationKey(orderId, itemId, idempotencyKey, "update");
                inventoryClient.updateOrderItemReservation(
                        downstreamKey,
                        orderId,
                        itemId,
                        new InventoryReservationQuantityRequest(request.quantity()));

                item.setQuantity(request.quantity());
                OrderItem updatedItem = orderItemRepository.save(item);
                recalculateTotalAmount(orderId);
                OrderItemResponse result = orderMapper.toOrderItemResponse(updatedItem);
                completeIdempotencyRecord(idempotencyKey, "UPDATE_ITEM", result, 200);
                return result;
            });
            if (response == null) {
                throw new IllegalStateException("Failed to update order item");
            }
            return response;
        } catch (Exception e) {
            clearIdempotencyRecord(idempotencyKey, "UPDATE_ITEM");
            throw e;
        }
    }

    public OrderResponse removeOrderItem(Long orderId, Long itemId, String idempotencyKey, String subject) {
        String ownerSubject = requireSubject(subject);
        validateItemChangeRequest(orderId, itemId, idempotencyKey);

        Order ownedOrder = orderRepository.findByIdAndOwnerSubject(orderId, ownerSubject)
                .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));
        requirePendingOrder(ownedOrder);

        String requestHash = requestHasher.hash(Map.of(
                "orderId", orderId,
                "itemId", itemId,
                "ownerSubject", ownerSubject));

        OrderResponse cachedResponse = claimOrFetch(
                idempotencyKey, "DELETE_ITEM", requestHash, OrderResponse.class);
        if (cachedResponse != null) {
            return cachedResponse;
        }

        try {
            OrderResponse response = template.execute(status -> {
                Order order = orderRepository.findByIdAndOwnerSubjectForUpdate(orderId, ownerSubject)
                        .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));
                requirePendingOrder(order);
                OrderItem item = orderItemRepository.findByIdAndOrderId(itemId, orderId)
                        .orElseThrow(() -> new NoSuchElementException(
                                "Order item not found with id: " + itemId + " for order: " + orderId));

                inventoryClient.releaseOrderItem(
                        new InventoryReservationActionRequest(orderId, itemId));
                orderItemRepository.delete(item);
                recalculateTotalAmount(orderId);

                OrderResponse result = getOrder(orderId, ownerSubject);
                completeIdempotencyRecord(idempotencyKey, "DELETE_ITEM", result, 200);
                return result;
            });
            if (response == null) {
                throw new IllegalStateException("Failed to remove order item");
            }
            return response;
        } catch (Exception e) {
            clearIdempotencyRecord(idempotencyKey, "DELETE_ITEM");
            throw e;
        }
    }

    public String updateOrderStatus(Long orderId, OrderStatus newStatus, String subject) {
        String ownerSubject = requireSubject(subject);
        String result = template.execute(status -> {
            Order order = orderRepository.findByIdAndOwnerSubjectForUpdate(orderId, ownerSubject)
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
        });
        if (result == null) {
            throw new IllegalStateException("Failed to update order status");
        }
        return result;
    }

    private void validateItemChangeRequest(Long orderId, Long itemId, String idempotencyKey) {
        if (orderId == null || orderId <= 0 || itemId == null || itemId <= 0) {
            throw new IllegalArgumentException("Order id and order item id must be greater than zero");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException("Idempotency-Key header is required");
        }
        if (idempotencyKey.length() > 255) {
            throw new IllegalArgumentException("Idempotency-Key must not exceed 255 characters");
        }
    }

    private void requirePendingOrder(Order order) {
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new IllegalStateException("Cannot change items on an order with status: " + order.getStatus());
        }
    }

    private String downstreamItemOperationKey(Long orderId, Long itemId, String idempotencyKey, String operation) {
        String keyHash = requestHasher.hash(Map.of("idempotencyKey", idempotencyKey));
        return "order-" + orderId + "-item-" + itemId + "-" + operation + "-" + keyHash;
    }

    private void completeIdempotencyRecord(String key, String operationType, Object response, int status) {
        template.executeWithoutResult(transactionStatus -> {
            IdempotencyId keyId = new IdempotencyId(key, operationType);
            IdempotencyRecord record = idempotencyRepository.findById(keyId)
                    .orElseThrow(() -> new IllegalStateException("Idempotency record missing"));
            record.setStatus(IdempotencyRecord.Status.COMPLETED);
            record.setResponseStatus(status);
            record.setResponseBody(serialize(response));
            idempotencyRepository.save(record);
        });
    }

    private void clearIdempotencyRecord(String key, String operationType) {
        template.executeWithoutResult(
                transactionStatus -> idempotencyRepository.deleteById(new IdempotencyId(key, operationType)));
    }

    public OrderResponse getOrder(Long orderId, String ownerSubject) {
        String subject = requireSubject(ownerSubject);
        Order order = orderRepository.findByIdAndOwnerSubject(orderId, subject)
                .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));
        List<OrderItemResponse> itemResponses = orderItemRepository.findByOrderId(orderId).stream()
                .map(orderMapper::toOrderItemResponse)
                .toList();

        return orderMapper.toOrderResponse(order, itemResponses);
    }

    private void recalculateTotalAmount(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new NoSuchElementException("Order not found with id: " + orderId));
        List<OrderItem> items = orderItemRepository.findByOrderId(orderId);
        BigDecimal total = items.stream()
                .map(i -> i.getPriceAtPurchase().multiply(BigDecimal.valueOf(i.getQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        order.setTotalAmount(total);
        orderRepository.save(order);
    }

    private String requireSubject(String ownerSubject) {
        if (ownerSubject == null || ownerSubject.isBlank()) {
            throw new IllegalArgumentException("ownerSubject is required");
        }
        return ownerSubject;
    }

}
