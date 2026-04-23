# Phân Tích Vấn Đề Transaction Management - E-Commerce Payment System

## 1. Nguyên Nhân Root Cause

### Tại sao đơn hàng bị cập nhật sai trạng thái?

```java
public void processPayment(Long orderId, Long walletId, double totalAmount) {
    Session session = HibernateUtils.getSessionFactory().openSession();
    try {
        // 1. Cập nhật trạng thái đơn hàng
        Order order = session.get(Order.class, orderId);
        order.setStatus("PAID");              // Chỉ set trong bộ nhớ Java (Persistence Context)
        session.update(order);                 // Ghi vào buffer của Session, CHƯA commit

        // Giả lập lỗi hệ thống
        if (true) throw new RuntimeException("Kết nối đến cổng thanh toán thất bại!");

        // 2. Trừ tiền trong ví khách hàng (Không bao giờ đạt được)
        Wallet wallet = session.get(Wallet.class, walletId);
        wallet.setBalance(wallet.getBalance() - totalAmount);
        session.update(wallet);

    } catch (Exception e) {
        System.out.println("Lỗi hệ thống: " + e.getMessage());
        // KHÔNG CÓ rollback()
    } finally {
        session.close();  // Session tự động commit khi close!
    }
}
```

### Vòng đời Transaction bị thiếu:

| Bước | Lệnh Cần Thiết | Tình Trạng Hiện Tại | Hậu Quả |
|------|---------------|-------------------|---------|
| 1 | `session.beginTransaction()` | THIẾU | Không có transaction scope rõ ràng |
| 2 | `update()` / `save()` | Có | Ghi vào Session buffer |
| 3 | Error handling | THIẾU | Không rollback |
| 4 | `transaction.commit()` | THIẾU | Session auto-commit mất kiểm soát |
| 5 | `transaction.rollback()` | THIẾU | Không hủy khi lỗi |
| 6 | `session.close()` | Có | Nhưng quá muộn |

---

## 2. Cơ Chế Hoạt Động - Tại Sao Session Tự Động Commit?

### Hành Vi Mặc Định của Hibernate Session:

```
┌─────────────────────────────────────────┐
│  Session mở (Hibernate 5.x)            │
├─────────────────────────────────────────┤
│  • Nếu KHÔNG gọi beginTransaction():   │
│    → AutoCommit = TRUE (mặc định)       │
│  • Mỗi lệnh SQL được thực thi ngay lập │
│    tức và commit tự động               │
│  • Session.close() vẫn commit remain   │
│    data                                 │
└─────────────────────────────────────────┘
```

### Timeline Thực Tế của Bug:

```
T0: Session mở
    ├─ AutoCommit = TRUE (mặc định)
T1: session.get(Order.class, orderId)
    ├─ Load Order vào Persistence Context
T2: order.setStatus("PAID")
    ├─ Đánh dấu Order là DIRTY (cần update)
T3: session.update(order)
    ├─ SQL UPDATE Order được sinh ra
    ├─ SQL được thực thi NGAY ở database (vì AutoCommit)
    └─ Order đã được cập nhật tại database!
T4: if (true) throw RuntimeException(...)
    ├─ Exception xảy ra
    ├─ Nhảy vào catch block
    ├─ KHÔNG CÓ transaction.rollback()
    └─ Thay vào đó: System.out.println() - chỉ log!
T5: finally { session.close() }
    ├─ Wallet UPDATE không bao giờ thực thi (code không đạt)
    ├─ Order UPDATE đã commit ở database (T3)
    └─ DỮ LIỆU BẤT CỨU!
```

---

## 3. Các Lệnh Transaction Lifecycle Bị Thiếu

### Transaction Lifecycle Pattern:

```java
Transaction tx = null;
try {
    tx = session.beginTransaction();        // 🔧 LỀN 1: KHI ĐÃ
    // Thực thi các operation
    tx.commit();                            // 🔧 LỀN 2: COMMIT
} catch (Exception e) {
    if (tx != null) tx.rollback();          // 🔧 LỌN 3: ROLLBACK
    throw e;
} finally {
    session.close();                        // 🔧 LỌN 4: ĐÓ SẠN
}
```

### Các Lệnh Thiếu:

| Lệnh | Chức Năng | Tác Dụng |
|------|----------|---------|
| `beginTransaction()` | Bắt đầu transaction scope | Tắt AutoCommit, mở atomic operation |
| `commit()` | Xác nhận toàn bộ thay đổi | Ghi tất cả changes vào DB cùng lúc |
| `rollback()` | Hủy toàn bộ thay đổi | Khôi phục DB về trạng thái ban đầu nếu lỗi |
| Exception handling | Bắt lỗi | Trigger rollback |

---

## 4. Kiến Thức Về Transaction ACID

### Các Quy Tắc Bắt Buộc:

**Atomicity (Tính Nguyên Tử):** 
- Hoặc CÙNG COMMIT (Order + Wallet), hoặc CÙNG ROLLBACK
- ❌ KHÔNG có trạng thái "Half-committed" (Order paid, Wallet không trừ)

**Consistency (Tính Nhất Quán):**
- Business Rules: "Order paid" ⟺ "Wallet deducted"
- ❌ Hiện tại: Order paid nhưng Wallet không deducted = INCONSISTENT

**Isolation (Tính Cô Lập):**
- Các transaction khác không nhìn thấy changes chưa commit

**Durability (Tính Bền Vững):**
- Khi commit, dữ liệu lưu vĩnh viễn

---

## 5. Sơ Đồ Luồng So Sánh

### Luồng Hiện Tại (BUG):
```
┌─────────┐  
│ Request │  
└────┬────┘  
     ↓
┌─────────────────────────┐
│ Session.get(Order)      │  
│ Order.setStatus("PAID") │  
│ Session.update(Order)   │  
│ SQL UPDATE thực thi   │─→ DB: Order UPDATED
└────┬────────────────────┘
     ↓ Exception
┌─────────────────────────┐
│ catch { println() }     │  
│ Không rollback        │  
└────┬────────────────────┘
     ↓
┌─────────────────────────┐
│ finally { close() }     │  
│ Wallet update SKIPPED │  
└─────────────────────────┘

Kết Quả: Order PAID ≠ Wallet deducted (BẤT CỨU DỮ LIỆU)
```

### Luồng Đúng (FIX):
```
┌─────────┐  
│ Request │  
└────┬────┘  
     ↓
┌──────────────────────────────┐
│ tx = beginTransaction()       │  
│ Session.get(Order)           │  
│ Order.setStatus("PAID")      │  
│ Session.update(Order)        │  
│ [CHƯA ghi DB - chỉ buffer]   │  
│ Session.get(Wallet)          │  
│ Wallet.setBalance(...)       │  
│ Session.update(Wallet)       │  
│ [CHƯA ghi DB - chỉ buffer]   │  
│ tx.commit()               │──→ DB: Order + Wallet UPDATED (atomic)
└──────────────────────────────┘
     ↓ Exception
┌──────────────────────────────┐
│ catch { tx.rollback() }      │  
│ Hoàn tác tất cả thay đổi   │──→ DB: UNCHANGED (không có order/wallet update)
└──────────────────────────────┘
     ↓
┌──────────────────────────────┐
│ finally { close() }          │  
└──────────────────────────────┘

Kết Quả: Hoặc cả 2 thay đổi được lưu, hoặc cả 2 bị hủy
           (Luôn CONSISTENT)
```

---

## 6. Tóm Tắt

### Vấn Đề Chính:
1. **Thiếu `beginTransaction()`**: AutoCommit = TRUE, mỗi update tự động thực thi
2. **Thiếu `rollback()`**: Khi Exception, không có cơ chế hoàn tác
3. **Thiếu `commit()`**: Không có kiểm soát rõ ràng về atomic operation
4. **Vòng đời Transaction mất kiểm soát**: Session.close() tự động commit remaining changes

### Hậu Quả:
- **Data Inconsistency**: Order PAID nhưng Wallet không deducted
- **Lỗi Kinh Doanh**: Khách hàng bị tính tiền mà không mất tiền ví
- **Audit Trail Confused**: Log thấy Order paid nhưng Wallet balance không đổi

### Giải Pháp:
Sử dụng **Explicit Transaction Management** với `beginTransaction()`, `commit()`, `rollback()`
