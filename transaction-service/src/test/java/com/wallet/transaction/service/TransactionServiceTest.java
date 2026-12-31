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
    }
}
