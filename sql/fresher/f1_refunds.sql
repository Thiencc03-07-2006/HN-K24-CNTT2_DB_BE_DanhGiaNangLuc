-- F1. Lệnh CREATE TABLE refunds (xem đề). Chỉ tạo bảng refunds, không sửa bảng có sẵn.
create table refunds
(
    id         BIGINT AUTO_INCREMENT PRIMARY KEY,
    booking_id BIGINT       not null,
    amount     BIGINT       not null,
    reason     varchar(200) not null created_at timestamp not null DEFAULT CURRENT_TIMESTAMP,
    status  varchar(10) not null default 'PENDING'
    constraint fk_refunds_booking foreign key (booking_id) references bookings (id),
    constraint ck_refunds_amount check (amount > 0)
);