package app.product.session14.service;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.Transaction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import app.product.session14.model.entity.Order;
import app.product.session14.model.entity.Wallet;

import lombok.extern.slf4j.Slf4j;

@Service
@Slf4j
public class PaymentService {

    @Autowired
    private SessionFactory sessionFactory;

    public void processPaymentWrong(Long orderId, Long walletId, double totalAmount) {
        Session session = sessionFactory.openSession();
        try {

            Order order = session.get(Order.class, orderId);
            if (order == null) {
                throw new RuntimeException("Order không tồn tại: " + orderId);
            }
            order.setStatus("PAID");
            session.update(order);

            if (true) {
                throw new RuntimeException("Kết nối đến cổng thanh toán thất bại!");
            }

            Wallet wallet = session.get(Wallet.class, walletId);
            if (wallet == null) {
                throw new RuntimeException("Wallet không tồn tại: " + walletId);
            }
            if (wallet.getBalance() < totalAmount) {
                throw new RuntimeException("Số dư không đủ!");
            }
            wallet.setBalance(wallet.getBalance() - totalAmount);
            session.update(wallet);

        } catch (Exception e) {
            log.error("Lỗi hệ thống: " + e.getMessage(), e);

        } finally {
            session.close(); 
        }
    }

    public void processPayment(Long orderId, Long walletId, double totalAmount) {
        Session session = sessionFactory.openSession();
        Transaction tx = null;

        try {
            tx = session.beginTransaction();

            log.info("Transaction bắt đầu - Order ID: {}, Wallet ID: {}, Amount: {}",
                    orderId, walletId, totalAmount);
            Order order = session.get(Order.class, orderId);
            if (order == null) {
                throw new RuntimeException("Order không tồn tại: " + orderId);
            }

            if ("PAID".equals(order.getStatus())) {
                throw new RuntimeException("Order đã thanh toán rồi!");
            }

            order.setStatus("PAID");
            order.setUpdatedAt(System.currentTimeMillis());
            session.update(order);
            log.info("Order {} được đánh dấu PAID (chưa commit)", orderId);
            Wallet wallet = session.get(Wallet.class, walletId);
            if (wallet == null) {
                throw new RuntimeException("Wallet không tồn tại: " + walletId);
            }

            if (wallet.getBalance() < totalAmount) {
                throw new RuntimeException(
                        "Số dư không đủ! Balance: " + wallet.getBalance() + ", Required: " + totalAmount);
            }

            wallet.setBalance(wallet.getBalance() - totalAmount);
            wallet.setLastTransactionAt(System.currentTimeMillis());
            wallet.setUpdatedAt(System.currentTimeMillis());
            session.update(wallet);
            log.info("Wallet {} được trừ {} (chưa commit)", walletId, totalAmount);
            tx.commit();
            log.info("Transaction commit thành công! Order {} PAID, Wallet {} trừ {}",
                    orderId, walletId, totalAmount);

        } catch (Exception e) {
            if (tx != null && tx.isActive()) {
                tx.rollback();
                log.warn("Transaction rollback! Tất cả changes được hoàn tác. Error: {}",
                        e.getMessage());
            }

            log.error("Xử lý thanh toán thất bại: ", e);
            throw new RuntimeException("Xử lý thanh toán thất bại: " + e.getMessage(), e);

        } finally {

            if (session != null && session.isOpen()) {
                session.close();
                log.debug("Session closed");
            }
        }
    }
    public void testSuccessfulPayment() {
        try {
            processPayment(1L, 1L, 100.0);
            log.info("Test passed: Payment processed successfully");
        } catch (Exception e) {
            log.error("Test failed: " + e.getMessage());
        }
    }
    public void testRollbackScenario() {
        try {
            processPayment(1L, 1L, 100.0);
        } catch (Exception e) {
            log.info("Expected exception caught - transaction rolled back");
            log.info("   Order vẫn PENDING, Wallet không deducted (dữ liệu consistent)");
        }
    }
}
