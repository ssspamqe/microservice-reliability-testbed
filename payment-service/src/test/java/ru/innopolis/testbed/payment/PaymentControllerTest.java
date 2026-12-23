package ru.innopolis.testbed.payment;

import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentControllerTest {
    private static final UUID ORDER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private final PaymentController controller = new PaymentController();

    @Test
    void givenAnOrderId_whenSimulatingPayment_thenUsesTheOrderIdForTheReceipt() {
        var request = new PaymentController.PaymentRequest(ORDER_ID);

        var receipt = controller.simulate(request);

        assertThat(receipt.paymentId()).isEqualTo(ORDER_ID);
    }

    @Test
    void givenACompletedSimulatedPayment_whenRetryingTheSameOrder_thenReturnsTheSameReceipt() {
        var request = new PaymentController.PaymentRequest(ORDER_ID);
        var firstReceipt = controller.simulate(request);

        var retryReceipt = controller.simulate(request);

        assertThat(retryReceipt).isEqualTo(firstReceipt);
    }
}
