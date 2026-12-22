-- 환불하겠다는 기록. 결제사/예약 서비스를 부르기 전에 먼저 커밋해서, 호출 도중 서버가 죽어도 어디까지 하려던 것인지 남긴다.
-- refunded_at이 채워지면 끝난 것이고, refund_requested_at만 있고 refunded_at이 비어 있으면 마무리해야 하는 환불이다.
ALTER TABLE `payment`
  ADD COLUMN `refund_requested_at` datetime(6) DEFAULT NULL,
  ADD COLUMN `refund_requested_amount` int DEFAULT NULL,
  ADD COLUMN `refund_requested_percent` int DEFAULT NULL,
  ADD KEY `idx_payment_refund_requested` (`refund_requested_at`);
