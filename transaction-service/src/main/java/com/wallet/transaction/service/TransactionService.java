package com.wallet.transaction.service;

import com.wallet.transaction.client.NotificationClient;
import com.wallet.transaction.client.WalletClient;
import com.wallet.transaction.entity.Transaction;
import com.wallet.transaction.repository.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

@Service
public class TransactionService {

    private static final Logger log = LoggerFactory.getLogger(TransactionService.class);

    @Autowired
    private TransactionRepository repository;

    @Autowired
    private WalletClient walletClient;

    @Autowired
    private NotificationClient notificationClient;

    public Transaction transfer(Long senderId, Long receiverId, BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Transfer amount must be greater than zero");
        }

        // 1. Record PENDING transaction in its own DB commit (avoid holding a local DB tx across Feign calls)
        Transaction transaction = new Transaction();
        transaction.setSenderId(senderId);
        transaction.setReceiverId(receiverId);
        transaction.setAmount(amount);
        transaction.setStatus("PENDING");
        transaction.setTimestamp(LocalDateTime.now());
        Transaction savedTransaction = repository.save(transaction);

        boolean senderDebited = false;
        boolean receiverCredited = false;

        try {
            // 2. Deduct from Sender
            walletClient.updateBalance(senderId, amount.negate());
            senderDebited = true;

            // 3. Add to Receiver
            walletClient.updateBalance(receiverId, amount);
            receiverCredited = true;

            // 4. Mark Transaction SUCCESS
            savedTransaction.setStatus("SUCCESS");
            savedTransaction = repository.save(savedTransaction);
        } catch (Exception e) {
            compensateTransfer(savedTransaction, senderId, receiverId, amount, senderDebited, receiverCredited, e);
            throw e;
        }

        // 5. Send Notification (Async ideally, but sync for now)
        try {
            notificationClient.sendNotification(senderId, "Sent " + amount + " to " + receiverId);
            notificationClient.sendNotification(receiverId, "Received " + amount + " from " + senderId);
        } catch (Exception e) {
            // Log error but don't fail transaction
            log.error("Notification failed for transaction {}: {}", savedTransaction.getId(), e.getMessage());
        }

        return savedTransaction;
    }

    private void compensateTransfer(
            Transaction transaction,
            Long senderId,
            Long receiverId,
            BigDecimal amount,
            boolean senderDebited,
            boolean receiverCredited,
            Exception originalException
    ) {
        boolean compensationFailed = false;

        if (receiverCredited) {
            try {
                walletClient.updateBalance(receiverId, amount.negate());
            } catch (Exception ex) {
                compensationFailed = true;
                originalException.addSuppressed(ex);
                log.error("Failed to reverse receiver credit for transaction {} (receiverId={}, amount={})",
                        transaction.getId(), receiverId, amount, ex);
                // Do not refund sender if receiver reversal failed, to avoid creating money.
                senderDebited = false;
            }
        }

        if (senderDebited) {
            try {
                walletClient.updateBalance(senderId, amount);
            } catch (Exception ex) {
                compensationFailed = true;
                originalException.addSuppressed(ex);
                log.error("Failed to refund sender for transaction {} (senderId={}, amount={})",
                        transaction.getId(), senderId, amount, ex);
            }
        }

        try {
            transaction.setStatus(compensationFailed ? "COMPENSATION_FAILED" : "FAILED");
            repository.save(transaction);
        } catch (Exception ex) {
            originalException.addSuppressed(ex);
            log.error("Failed to update transaction {} status after transfer failure", transaction.getId(), ex);
        }
    }

    public List<Transaction> getHistory(Long userId) {
        List<Transaction> sent = repository.findBySenderId(userId);
        List<Transaction> received = repository.findByReceiverId(userId);
        sent.addAll(received);
        return sent;
    }
}
