package ru.innopolis.testbed.payment;

import java.time.Instant;
import java.util.UUID;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PaymentController {
    private static final Logger log = LoggerFactory.getLogger(PaymentController.class);

    @Operation(summary = "Simulate a payment",
            description = "Retrying with the same order ID returns the same payment ID.",
            responses = {
                @ApiResponse(responseCode = "201", description = "Payment simulated",
                        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = PaymentReceipt.class))),
                @ApiResponse(responseCode = "400", description = "Invalid request",
                        content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                                schema = @Schema(implementation = ApiError.class)))
            })
    @PostMapping("/payments")
    @ResponseStatus(HttpStatus.CREATED)
    PaymentReceipt simulate(@Valid @RequestBody PaymentRequest request) {
        log.info("payment_simulated orderId={}", request.orderId());
        return new PaymentReceipt(request.orderId());
    }

    record PaymentRequest(
            @NotNull @Schema(example = "11111111-1111-4111-8111-111111111111") UUID orderId) {}

    record PaymentReceipt(@NotNull UUID paymentId) {}

    record ApiError(Instant timestamp, int status, String error, String path) {}
}
