package com.wallet.transaction.service;

import com.wallet.transaction.client.NotificationClient;
import com.wallet.transaction.client.WalletClient;
import com.wallet.transaction.entity.Transaction;
import com.wallet.transaction.repository.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    @Mock
    private TransactionRepository repository;

    @Mock
    private WalletClient walletClient;

    @Mock
    private NotificationClient notificationClient;

    @InjectMocks
    private TransactionService service;

    @Test
    void rejectsNegativeTransferAmount() {
        assertThrows(IllegalArgumentException.class,
                () -> service.transfer(1L, 2L, new BigDecimal("-100")));

        verifyNoInteractions(walletClient, repository, notificationClient);
    }

    @Test
    void rejectsZeroTransferAmount() {
        assertThrows(IllegalArgumentException.class,
                () -> service.transfer(1L, 2L, BigDecimal.ZERO));

        verifyNoInteractions(walletClient, repository, notificationClient);
    }

    @Test
    void rejectsNullTransferAmount() {
        assertThrows(IllegalArgumentException.class,
                () -> service.transfer(1L, 2L, null));

        verifyNoInteractions(walletClient, repository, notificationClient);
    }

    @Test
    void allowsPositiveTransferAmount() {
        when(repository.save(any(Transaction.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Transaction tx = service.transfer(1L, 2L, new BigDecimal("50"));

        assertEquals(new BigDecimal("50"), tx.getAmount());
        assertEquals("SUCCESS", tx.getStatus());
        verify(walletClient).updateBalance(1L, new BigDecimal("-50"));
        verify(walletClient).updateBalance(2L, new BigDecimal("50"));
        verify(repository, times(2)).save(any(Transaction.class));
    }

    @Test
    void marksFailedWithoutRefundWhenDebitFails() {
        Transaction saved = new Transaction();
        when(repository.save(any(Transaction.class))).thenAnswer(invocation -> {
            Transaction tx = invocation.getArgument(0);
            saved.setStatus(tx.getStatus());
            return tx;
        });
        doThrow(new RuntimeException("Insufficient funds"))
                .when(walletClient).updateBalance(1L, new BigDecimal("-50"));

        assertThrows(RuntimeException.class,
                () -> service.transfer(1L, 2L, new BigDecimal("50")));

        assertEquals("FAILED", saved.getStatus());
        verify(walletClient, times(1)).updateBalance(anyLong(), any(BigDecimal.class));
        verifyNoInteractions(notificationClient);
    }

    @Test
    void refundsSenderAndMarksFailedWhenCreditFails() {
        Transaction saved = new Transaction();
        when(repository.save(any(Transaction.class))).thenAnswer(invocation -> {
            Transaction tx = invocation.getArgument(0);
            saved.setStatus(tx.getStatus());
            return tx;
        });
        doNothing().when(walletClient).updateBalance(1L, new BigDecimal("-50"));
        doThrow(new RuntimeException("Receiver wallet not found"))
                .when(walletClient).updateBalance(2L, new BigDecimal("50"));
        doNothing().when(walletClient).updateBalance(1L, new BigDecimal("50"));

        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> service.transfer(1L, 2L, new BigDecimal("50")));

        assertEquals("Receiver wallet not found", thrown.getMessage());
        assertEquals("FAILED", saved.getStatus());
        verify(walletClient).updateBalance(1L, new BigDecimal("-50"));
        verify(walletClient).updateBalance(2L, new BigDecimal("50"));
        verify(walletClient).updateBalance(1L, new BigDecimal("50"));
        verifyNoInteractions(notificationClient);
    }

    @Test
    void marksCompensationFailedWhenRefundFails() {
        Transaction saved = new Transaction();
        when(repository.save(any(Transaction.class))).thenAnswer(invocation -> {
            Transaction tx = invocation.getArgument(0);
            saved.setStatus(tx.getStatus());
            return tx;
        });
        doNothing().when(walletClient).updateBalance(1L, new BigDecimal("-50"));
        doThrow(new RuntimeException("Receiver wallet not found"))
                .when(walletClient).updateBalance(2L, new BigDecimal("50"));
        doThrow(new RuntimeException("Wallet service down"))
                .when(walletClient).updateBalance(1L, new BigDecimal("50"));

        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> service.transfer(1L, 2L, new BigDecimal("50")));

        assertEquals("Receiver wallet not found", thrown.getMessage());
        assertEquals(1, thrown.getSuppressed().length);
        assertEquals("COMPENSATION_FAILED", saved.getStatus());
        verifyNoInteractions(notificationClient);
    }

    @Test
    void reversesReceiverAndRefundsSenderWhenSuccessSaveFails() {
        when(repository.save(any(Transaction.class)))
                .thenAnswer(invocation -> invocation.getArgument(0)) // PENDING
                .thenThrow(new RuntimeException("DB error"))         // SUCCESS fails
                .thenAnswer(invocation -> invocation.getArgument(0)); // FAILED save succeeds

        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> service.transfer(1L, 2L, new BigDecimal("50")));

        assertEquals("DB error", thrown.getMessage());
        verify(walletClient).updateBalance(1L, new BigDecimal("-50"));
        verify(walletClient).updateBalance(2L, new BigDecimal("50"));
        verify(walletClient).updateBalance(2L, new BigDecimal("-50"));
        verify(walletClient).updateBalance(1L, new BigDecimal("50"));
        verifyNoInteractions(notificationClient);
    }
}
