package ru.innopolis.testbed.order;

import java.util.UUID;

import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.RequestMatcher;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

class OrderControllerTest {
    private static final String INVENTORY_URL = "http://inventory-service";
    private static final String PAYMENT_URL = "http://payment-service";
    private static final UUID ORDER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer downstream = MockRestServiceServer.bindTo(builder).build();
    private final OrderController controller = new OrderController(
            builder.clone().baseUrl(INVENTORY_URL).build(),
            builder.clone().baseUrl(PAYMENT_URL).build());

    @ParameterizedTest
    @ValueSource(strings = {
            "\"sku\":123,\"quantity\":1",
            "\"sku\":\"SKU-1\",\"quantity\":1.9",
            "\"sku\":\"SKU-1\",\"quantity\":\"1\""
    })
    void givenIncorrectJsonType_whenReadingRequest_thenRejectsCoercion(String fields) {
        var builder = JsonMapper.builder();
        new OrderApplication().strictRequestTypes().customize(builder);
        var mapper = builder.build();
        var body = "{\"orderId\":\"" + ORDER_ID + "\"," + fields + "}";

        var failure = catchThrowable(() -> mapper.readValue(body, OrderController.OrderRequest.class));

        assertThat(failure).isInstanceOf(MismatchedInputException.class);
    }

    @Test
    void givenSuccessfulReservationAndPayment_whenCreatingOrder_thenReturnsCompletedReceipt() {
        var order = new OrderController.OrderRequest(ORDER_ID, "SKU-1", 2);
        expectReservation();
        downstream.expect(postTo(PAYMENT_URL + "/payments"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"paymentId\":\"" + ORDER_ID + "\"}"));

        var receipt = controller.create(order);

        assertThat(receipt).isEqualTo(new OrderController.OrderReceipt(ORDER_ID, ORDER_ID, ORDER_ID, "COMPLETED"));
        downstream.verify();
    }

    @Test
    void givenInventoryConflict_whenCreatingOrder_thenRejectsItBeforeCallingPayment() {
        var order = new OrderController.OrderRequest(ORDER_ID, "SKU-1", 2);
        downstream.expect(postTo(INVENTORY_URL + "/reservations"))
                .andRespond(withStatus(HttpStatus.CONFLICT));

        var failure = catchThrowable(() -> controller.create(order));

        assertThat(failure).isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        downstream.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {409, 500})
    void givenPaymentFailureAfterReservation_whenCreatingOrder_thenReportsServiceUnavailable(int status) {
        var order = new OrderController.OrderRequest(ORDER_ID, "SKU-1", 2);
        expectReservation();
        downstream.expect(postTo(PAYMENT_URL + "/payments"))
                .andRespond(withStatus(HttpStatus.valueOf(status)));

        var failure = catchThrowable(() -> controller.create(order));

        assertThat(failure).isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        downstream.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 202, 302, 503})
    void givenUnexpectedInventoryStatus_whenCreatingOrder_thenStopsBeforePayment(int status) {
        var order = new OrderController.OrderRequest(ORDER_ID, "SKU-1", 2);
        downstream.expect(postTo(INVENTORY_URL + "/reservations"))
                .andRespond(withStatus(HttpStatus.valueOf(status)).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"reservationId\":\"" + ORDER_ID + "\"}"));

        var failure = catchThrowable(() -> controller.create(order));

        assertThat(failure).isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        downstream.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "invalid", "{}", "{\"reservationId\":\"22222222-2222-4222-8222-222222222222\"}"})
    void givenInvalidReservation_whenCreatingOrder_thenStopsBeforePayment(String receipt) {
        var order = new OrderController.OrderRequest(ORDER_ID, "SKU-1", 2);
        downstream.expect(postTo(INVENTORY_URL + "/reservations"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON).body(receipt));

        var failure = catchThrowable(() -> controller.create(order));

        assertThat(failure).isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        downstream.verify();
    }

    @Test
    void givenMismatchedPaymentId_whenCreatingOrder_thenRejectsTheReceipt() {
        var order = new OrderController.OrderRequest(ORDER_ID, "SKU-1", 2);
        expectReservation();
        downstream.expect(postTo(PAYMENT_URL + "/payments"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"paymentId\":\"22222222-2222-4222-8222-222222222222\"}"));

        var failure = catchThrowable(() -> controller.create(order));

        assertThat(failure).isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        downstream.verify();
    }

    private void expectReservation() {
        downstream.expect(postTo(INVENTORY_URL + "/reservations"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"reservationId\":\"" + ORDER_ID + "\"}"));
    }

    private static RequestMatcher postTo(String url) {
        return request -> {
            assertThat(request.getURI()).hasToString(url);
            assertThat(request.getMethod()).isEqualTo(HttpMethod.POST);
        };
    }
}
