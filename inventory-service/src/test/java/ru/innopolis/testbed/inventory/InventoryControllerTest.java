package ru.innopolis.testbed.inventory;

import java.util.UUID;

import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.MockMakers.SUBCLASS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class InventoryControllerTest {
    private static final UUID ORDER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final String SKU = "SKU-1";
    private static final int QUANTITY = 2;

    private final JdbcTemplate database = mock(JdbcTemplate.class, withSettings().mockMaker(SUBCLASS));
    private final InventoryController controller =
            new InventoryController(database, TransactionOperations.withoutTransaction());

    @ParameterizedTest
    @ValueSource(strings = {
            "\"sku\":123,\"quantity\":1",
            "\"sku\":\"SKU-1\",\"quantity\":1.9",
            "\"sku\":\"SKU-1\",\"quantity\":\"1\""
    })
    void givenIncorrectJsonType_whenReadingRequest_thenRejectsCoercion(String fields) {
        var builder = JsonMapper.builder();
        new InventoryApplication().strictRequestTypes().customize(builder);
        var mapper = builder.build();
        var body = "{\"orderId\":\"" + ORDER_ID + "\"," + fields + "}";

        var failure = catchThrowable(() -> mapper.readValue(body, InventoryController.ReservationRequest.class));

        assertThat(failure).isInstanceOf(MismatchedInputException.class);
    }

    @Test
    void givenAvailableStock_whenReserving_thenReturnsReservationAndDebitsStock() {
        var request = new InventoryController.ReservationRequest(ORDER_ID, SKU, QUANTITY);
        when(database.update(startsWith("INSERT INTO reservations"), eq(ORDER_ID), eq(SKU), eq(QUANTITY)))
                .thenReturn(1);
        when(database.update(startsWith("UPDATE stock"), eq(QUANTITY), eq(SKU), eq(QUANTITY)))
                .thenReturn(1);

        var reservation = controller.reserve(request);

        assertThat(reservation.reservationId()).isEqualTo(ORDER_ID);
        verify(database).update(startsWith("UPDATE stock"), eq(QUANTITY), eq(SKU), eq(QUANTITY));
    }

    @Test
    void givenAnIdenticalReservation_whenRetrying_thenReturnsItWithoutDebitingStockAgain() {
        var request = new InventoryController.ReservationRequest(ORDER_ID, SKU, QUANTITY);
        when(database.update(startsWith("INSERT INTO reservations"), eq(ORDER_ID), eq(SKU), eq(QUANTITY)))
                .thenReturn(0);
        when(database.queryForObject(startsWith("SELECT sku, quantity"),
                ArgumentMatchers.<RowMapper<InventoryController.ReservationRequest>>any(), eq(ORDER_ID)))
                .thenReturn(request);

        var reservation = controller.reserve(request);

        assertThat(reservation.reservationId()).isEqualTo(ORDER_ID);
        verify(database, never()).update(startsWith("UPDATE stock"), anyInt(), anyString(), anyInt());
    }

    @Test
    void givenAnExistingOrderWithDifferentQuantity_whenReserving_thenRejectsTheConflict() {
        var request = new InventoryController.ReservationRequest(ORDER_ID, SKU, QUANTITY);
        var existing = new InventoryController.ReservationRequest(ORDER_ID, SKU, QUANTITY + 1);
        when(database.update(startsWith("INSERT INTO reservations"), eq(ORDER_ID), eq(SKU), eq(QUANTITY)))
                .thenReturn(0);
        when(database.queryForObject(startsWith("SELECT sku, quantity"),
                ArgumentMatchers.<RowMapper<InventoryController.ReservationRequest>>any(), eq(ORDER_ID)))
                .thenReturn(existing);

        var failure = catchThrowable(() -> controller.reserve(request));

        assertThat(failure).isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(database, never()).update(startsWith("UPDATE stock"), anyInt(), anyString(), anyInt());
    }

    @Test
    void givenInsufficientStock_whenReserving_thenRejectsTheReservation() {
        var request = new InventoryController.ReservationRequest(ORDER_ID, SKU, QUANTITY);
        when(database.update(startsWith("INSERT INTO reservations"), eq(ORDER_ID), eq(SKU), eq(QUANTITY)))
                .thenReturn(1);
        when(database.update(startsWith("UPDATE stock"), eq(QUANTITY), eq(SKU), eq(QUANTITY)))
                .thenReturn(0);

        var failure = catchThrowable(() -> controller.reserve(request));

        assertThat(failure).isInstanceOfSatisfying(ResponseStatusException.class, error -> {
            assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(error.getReason()).isEqualTo("Stock unavailable");
        });
    }
}
