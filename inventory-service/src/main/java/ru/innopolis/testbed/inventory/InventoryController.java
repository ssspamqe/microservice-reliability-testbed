package ru.innopolis.testbed.inventory;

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
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class InventoryController {
    private static final Logger log = LoggerFactory.getLogger(InventoryController.class);

    private final JdbcTemplate database;
    private final TransactionOperations transactions;

    InventoryController(JdbcTemplate database, TransactionOperations transactions) {
        this.database = database;
        this.transactions = transactions;
    }

    @Operation(summary = "Reserve stock",
            description = "Retrying with the same order ID, SKU, and quantity returns the existing reservation.",
            responses = {
                @ApiResponse(responseCode = "201", description = "Stock reserved",
                        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = Reservation.class))),
                @ApiResponse(responseCode = "400", description = "Invalid request",
                        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = ApiError.class))),
                @ApiResponse(responseCode = "409", description = "Insufficient stock or the order ID is already associated with a different reservation",
                        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = ApiError.class))),
                @ApiResponse(responseCode = "503", description = "The PostgreSQL operation could not be completed",
                        content = @Content)
            })
    @PostMapping("/reservations")
    @ResponseStatus(HttpStatus.CREATED)
    public Reservation reserve(@Valid @RequestBody ReservationRequest request) {
        boolean created = transactions.execute(status -> insertReservation(request));
        if (created) {
            log.info("stock_reserved orderId={} sku={} quantity={}", request.orderId(), request.sku(), request.quantity());
        } else {
            log.info("reservation_reused orderId={}", request.orderId());
        }
        return new Reservation(request.orderId());
    }

    private boolean insertReservation(ReservationRequest request) {
        int added = database.update("""
                INSERT INTO reservations (order_id, sku, quantity) VALUES (?, ?, ?)
                ON CONFLICT (order_id) DO NOTHING
                """, request.orderId(), request.sku(), request.quantity());

        if (added == 0) {
            var existing = database.queryForObject("""
                    SELECT sku, quantity FROM reservations WHERE order_id = ?
                    """, (row, index) -> new ReservationRequest(
                    request.orderId(), row.getString("sku"), row.getInt("quantity")), request.orderId());
            if (!request.equals(existing)) {
                log.info("reservation_conflict orderId={}", request.orderId());
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Order ID used for a different reservation");
            }
            return false;
        }

        int updated = database.update("""
                UPDATE stock SET available = available - ?
                WHERE sku = ? AND available >= ?
                """, request.quantity(), request.sku(), request.quantity());
        if (updated == 0) {
            log.info("stock_unavailable orderId={} sku={}", request.orderId(), request.sku());
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock unavailable");
        }

        return true;
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    void databaseUnavailable(RuntimeException error) {
        log.warn("database_operation_failed error={} cause={}", error.getClass().getSimpleName(),
                NestedExceptionUtils.getMostSpecificCause(error).getClass().getSimpleName());
    }

    record ReservationRequest(
            @NotNull @Schema(example = "11111111-1111-4111-8111-111111111111") UUID orderId,
            @NotNull @Pattern(regexp = "^[A-Z0-9-]{1,32}$") @Schema(example = "SKU-1") String sku,
            @Min(1) @Schema(requiredMode = Schema.RequiredMode.REQUIRED, example = "1",
                    description = "Positive JSON integer. Quoted and fractional values are rejected.") int quantity) {}

    record Reservation(@NotNull UUID reservationId) {}

    record ApiError(Instant timestamp, int status, String error, String path) {}
}
