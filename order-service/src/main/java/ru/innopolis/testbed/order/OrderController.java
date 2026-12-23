package ru.innopolis.testbed.order;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@RestController
class OrderController {
    private static final Logger log = LoggerFactory.getLogger(OrderController.class);
    private static final String RESERVATIONS = "/reservations";
    private static final String PAYMENTS = "/payments";

    private final RestClient inventory;
    private final RestClient payment;

    @Autowired
    OrderController(
            RestClient.Builder builder,
            @Value("${testbed.inventory.url:http://localhost:8081}") String inventoryUrl,
            @Value("${testbed.payment.url:http://localhost:8082}") String paymentUrl) {
        var client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(1))
                .build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(4));
        inventory = builder.clone().requestFactory(factory).baseUrl(inventoryUrl).build();
        payment = builder.clone().requestFactory(factory).baseUrl(paymentUrl).build();
    }

    OrderController(RestClient inventory, RestClient payment) {
        this.inventory = inventory;
        this.payment = payment;
    }

    @Operation(summary = "Place an order",
            description = "Stock is reserved before payment. If payment fails, the reservation remains. "
                    + "Retry with the same order ID, SKU, and quantity.",
            responses = {
                @ApiResponse(responseCode = "201", description = "Order completed",
                        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = OrderReceipt.class))),
                @ApiResponse(responseCode = "400", description = "Invalid request",
                        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = ApiError.class))),
                @ApiResponse(responseCode = "409", description = "Insufficient stock or order details conflict with an earlier request",
                        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = ApiError.class))),
                @ApiResponse(responseCode = "503", description = "Inventory or payment service is unavailable or returned an invalid response",
                        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = ApiError.class)))
            })
    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    OrderReceipt create(@Valid @RequestBody OrderRequest order) {
        Reservation reservation = call(inventory, RESERVATIONS, order, Reservation.class, order.orderId());
        if (!order.orderId().equals(reservation.reservationId())) {
            log.warn("invalid_reservation_receipt orderId={}", order.orderId());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Invalid reservation receipt");
        }
        Payment paymentReceipt = call(payment, PAYMENTS, new PaymentRequest(order.orderId()), Payment.class,
                order.orderId());
        if (!order.orderId().equals(paymentReceipt.paymentId())) {
            log.warn("invalid_payment_receipt orderId={}", order.orderId());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Invalid payment receipt");
        }
        log.info("order_completed orderId={} sku={} quantity={}", order.orderId(), order.sku(), order.quantity());
        return new OrderReceipt(order.orderId(), reservation.reservationId(), paymentReceipt.paymentId(), "COMPLETED");
    }

    private <T> T call(RestClient client, String path, Object request, Class<T> type, UUID orderId) {
        try {
            T response = client.post().uri(path).body(request).retrieve()
                    .onStatus(status -> status.value() != HttpStatus.CREATED.value(),
                            (req, res) -> rejectResponse(path, res.getStatusCode().value(), orderId))
                    .body(type);
            if (response == null) {
                throw new RestClientException("Empty downstream response");
            }
            return response;
        } catch (RestClientException | InvalidMediaTypeException e) {
            log.warn("downstream_unavailable path={} error={} orderId={}", path, e.getClass().getSimpleName(), orderId);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Downstream unavailable", e);
        }
    }

    private static void rejectResponse(String path, int status, UUID orderId) {
        if (RESERVATIONS.equals(path) && status == HttpStatus.CONFLICT.value()) {
            log.info("order_rejected downstream={} orderId={}", path, orderId);
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        log.warn("downstream_response_error path={} status={} orderId={}", path, status, orderId);
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Unexpected downstream status");
    }

    record OrderRequest(
            @NotNull @Schema(example = "11111111-1111-4111-8111-111111111111") UUID orderId,
            @NotNull @Pattern(regexp = "^[A-Z0-9-]{1,32}$") @Schema(example = "SKU-1") String sku,
            @Min(1) @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "1",
                    description = "Positive JSON integer. Quoted and fractional values are rejected.") int quantity) {}

    record Reservation(UUID reservationId) {}
    record PaymentRequest(UUID orderId) {}
    record Payment(UUID paymentId) {}
    record OrderReceipt(
            @NotNull UUID orderId,
            @NotNull UUID reservationId,
            @NotNull UUID paymentId,
            @NotNull @Schema(allowableValues = "COMPLETED") String status) {}

    record ApiError(Instant timestamp, int status, String error, String path) {}
}
