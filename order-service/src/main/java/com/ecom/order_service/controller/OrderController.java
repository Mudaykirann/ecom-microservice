package com.ecom.order_service.controller;

import java.net.URI;
import java.util.NoSuchElementException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import feign.FeignException;

import com.ecom.order_service.dto.AddOrderItemRequest;
import com.ecom.order_service.dto.OrderItemResponse;
import com.ecom.order_service.dto.OrderPageResponse;
import com.ecom.order_service.dto.OrderResponse;
import com.ecom.order_service.dto.UpdateOrderItemRequest;
import com.ecom.order_service.model.OrderStatus;
import com.ecom.order_service.services.OrderService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/orders")
@Validated
public class OrderController {

    private static final Logger log = LoggerFactory.getLogger(OrderController.class);

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @GetMapping
    public ResponseEntity<OrderPageResponse> listOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) OrderStatus status,
            @AuthenticationPrincipal Jwt jwt) {
        String subject = requireSubject(jwt);
        return ResponseEntity.ok(orderService.listOrders(page, size, status, subject));
    }

    @PostMapping("/place/{productId}")
    public ResponseEntity<String> placeOrder(
            @PathVariable Long productId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @AuthenticationPrincipal Jwt jwt) {
        String result = orderService.placeOrder(productId, idempotencyKey, requireSubject(jwt));
        return ResponseEntity.status(HttpStatus.CREATED).body(result);
    }

    @PostMapping
    public ResponseEntity<OrderResponse> createOrder(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @AuthenticationPrincipal Jwt jwt) {
        OrderResponse created = orderService.createOrder(idempotencyKey, requireSubject(jwt));
        return ResponseEntity
                .created(URI.create("/api/v1/orders/" + created.id()))
                .body(created);
    }

    @GetMapping("/{orderId}")
    public ResponseEntity<OrderResponse> getOrder(@PathVariable Long orderId, @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(orderService.getOrder(orderId, requireSubject(jwt)));
    }

    @PostMapping("/{orderId}/items")
    public ResponseEntity<OrderItemResponse> addOrderItem(
            @PathVariable Long orderId,
            @RequestHeader("Idempotency-Key") String downstreamKey,
            @Valid @RequestBody AddOrderItemRequest orderItem,
            @AuthenticationPrincipal Jwt jwt) {
        var saved = orderService.addOrderItem(orderId, orderItem, downstreamKey, requireSubject(jwt));
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @PutMapping("/{orderId}/items/{itemId}")
    public ResponseEntity<OrderItemResponse> updateOrderItem(
            @PathVariable Long orderId,
            @PathVariable Long itemId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody UpdateOrderItemRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity
                .ok(orderService.updateOrderItem(orderId, itemId, request, idempotencyKey, requireSubject(jwt)));
    }

    @DeleteMapping("/{orderId}/items/{itemId}")
    public ResponseEntity<OrderResponse> removeOrderItem(
            @PathVariable Long orderId,
            @PathVariable Long itemId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(orderService.removeOrderItem(orderId, itemId, idempotencyKey, requireSubject(jwt)));
    }

    @PatchMapping("/{orderId}/status")
    public ResponseEntity<StatusUpdateResponse> updateOrderStatus(
            @PathVariable Long orderId,
            @RequestParam("newStatus") OrderStatus newStatus,
            @AuthenticationPrincipal Jwt jwt) {
        String message = orderService.updateOrderStatus(orderId, newStatus, requireSubject(jwt));
        return ResponseEntity.ok(new StatusUpdateResponse(orderId, newStatus, message));
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(NoSuchElementException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse(HttpStatus.NOT_FOUND.value(), ex.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleBadRequest(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(new ErrorResponse(HttpStatus.BAD_REQUEST.value(), ex.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ErrorResponse> handleConflict(IllegalStateException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new ErrorResponse(HttpStatus.CONFLICT.value(), ex.getMessage()));
    }

    @ExceptionHandler(FeignException.NotFound.class)
    public ResponseEntity<ErrorResponse> handleDownstreamNotFound(FeignException.NotFound ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new ErrorResponse(HttpStatus.NOT_FOUND.value(), "Product or inventory was not found"));
    }

    @ExceptionHandler(FeignException.class)
    public ResponseEntity<ErrorResponse> handleDownstreamFailure(FeignException ex) {
        log.error("Downstream Feign request failed with status {}", ex.status(), ex);
        HttpStatus status = switch (ex.status()) {
            case 400, 422 -> HttpStatus.CONFLICT;
            case 409 -> HttpStatus.CONFLICT;
            default -> HttpStatus.BAD_GATEWAY;
        };
        String message = ex.status() == 409 && isInventoryReservation(ex)
                ? "Inventory reservation rejected: product inventory is missing or available stock is insufficient."
                : "A dependent service request failed. Check the Order service logs for details.";
        return ResponseEntity.status(status)
                .body(new ErrorResponse(status.value(), message));
    }

    private boolean isInventoryReservation(FeignException ex) {
        return ex.request() != null
                && ex.request().url().contains("/api/inventory/")
                && (ex.request().url().endsWith("/reserve")
                        || ex.request().url().contains("/reservations/"));
    }

    public record StatusUpdateResponse(Long orderId, OrderStatus status, String message) {
    }

    public record ErrorResponse(int status, String message) {
    }

    private String requireSubject(Jwt jwt) {
        if (jwt == null) {
            throw new AccessDeniedException("Authentication required");
        }
        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new AccessDeniedException("JWT missing required 'sub' claim");
        }
        return subject;
    }
}