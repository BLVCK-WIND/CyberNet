import { CustomerSelect } from '@/components/common/CustomerSelect';
import { useCustomerAccount } from '@/hooks/useAccountDirectory';
import React, { useEffect, useState } from 'react';
import { Modal, Button, Tag, App } from 'antd';
import {
  ClockPlus,
  Coins,
  QrCode,
  Banknote,
  CheckCircle2,
  Printer,
  User,
  ShieldCheck,
  Monitor,
  UserPlus,
} from 'lucide-react';
import { useQueryClient } from '@tanstack/react-query';
import dayjs from 'dayjs';
import { useAuthStore } from '@/store/authStore';
import { getApiErrorMessage } from '@/utils/apiError';
import {
  isUsableNumber, isWholeVnd, MIN_SALE_LIMITS, MIN_SALE_MINUTES, minutesError, standardMinutesFor, vndAmountError,
  VND_FORMAT_MESSAGE, WHOLE_VND_MESSAGE, type FieldNumber,
} from '@/utils/vndAmount';
import { VndAmountInput, WholeNumberInput } from '@/components/common/VndAmountInput';
import { GlassCard } from '@/components/ui/GlassCard';
import { ZoneBadge } from '@/components/common/ZoneBadge';
import { RegisterCustomerModal } from './RegisterCustomerModal';
import {
  cancelTimePurchaseSale, confirmTimePurchaseWithRecovery, finishTimePurchaseSale,
  invalidateTimePurchaseQueries, submitTimePurchaseSale, usePendingTimePurchase,
} from '../hooks/useTimePurchaseSale';
import type { FloorMapComputerItem } from '@/types/computer';
import type { TimePurchaseResponse, PaymentMethod } from '@/types/timePurchase';
import type { VietQrResponse } from '@/types/order';

interface SellTimeModalProps {
  open: boolean;
  initialAccountId?: number | null;
  targetComputer?: FloorMapComputerItem | null;
  onClose: () => void;
  onSuccess?: (timePurchase: TimePurchaseResponse) => void;
}

// Các mệnh giá nạp tiền mặt phổ biến tại tiệm net Việt Nam
const PRESET_AMOUNTS = [
  { amount: 10000, label: '10.000 đ' },
  { amount: 20000, label: '20.000 đ' },
  { amount: 50000, label: '50.000 đ', isPopular: true },
  { amount: 100000, label: '100.000 đ' },
  { amount: 200000, label: '200.000 đ' },
  { amount: 500000, label: '500.000 đ' },
];

export const SellTimeModal: React.FC<SellTimeModalProps> = ({
  open,
  initialAccountId,
  targetComputer,
  onClose,
  onSuccess,
}) => {
  const { message } = App.useApp();
  const queryClient = useQueryClient();
  const actorId = useAuthStore((state) => state.user?.id);
  const pendingSale = usePendingTimePurchase(actorId);

  const [step, setStep] = useState<'FORM' | 'QR_PAYMENT' | 'SUCCESS'>('FORM');
  const [selectedAccountId, setSelectedAccountId] = useState<number | null>(null);
  const [selectedAmount, setSelectedAmount] = useState<FieldNumber>(50000);
  const [selectedMinutes, setSelectedMinutes] = useState<FieldNumber>(300);
  const [showErrors, setShowErrors] = useState(false);
  const [isCustomAmount, setIsCustomAmount] = useState<boolean>(false);
  const [paymentMethod, setPaymentMethod] = useState<PaymentMethod>('CASH');

  const [submitting, setSubmitting] = useState(false);
  const [registerModalOpen, setRegisterModalOpen] = useState(false);
  const [confirmingQr, setConfirmingQr] = useState(false);
  const [createdPurchase, setCreatedPurchase] = useState<TimePurchaseResponse | null>(null);
  const [vietQrData, setVietQrData] = useState<VietQrResponse | null>(null);
  const [qrAttempt, setQrAttempt] = useState<{ key: string; confirmationStarted: boolean } | null>(null);

  const BASE_TARIFF = 10000;

  // Khôi phục & khởi tạo giá trị khi mở modal
  useEffect(() => {
    if (open) {
      setStep('FORM');
      setSelectedAccountId(initialAccountId || null);

      setSelectedAmount(50000);
      setSelectedMinutes(300); // 50.000đ = 300 phút chuẩn Standard cơ sở
      setIsCustomAmount(false);
      setShowErrors(false);
      setPaymentMethod('CASH');
      setCreatedPurchase(null);
      setVietQrData(null);
    }
  }, [open, initialAccountId]);

  const { data: selectedAccount } = useCustomerAccount(selectedAccountId, open);
  const activeSession = targetComputer?.activeSession;
  const selectedSession = activeSession?.accountId === selectedAccountId ? activeSession : null;
  const pricePerHour = Number(selectedSession?.pricePerHour ?? targetComputer?.pricePerHour) || BASE_TARIFF;

  // Số phút chuẩn Standard (cơ sở lưu vào bảng accounts trong DB)
  const standardMinutes = isUsableNumber(selectedMinutes) ? selectedMinutes : 0;
  // Số phút thực tế chơi được tại máy hiện tại (nếu mở nạp từ máy)
  const machinePlayableMinutes = Math.floor((standardMinutes * BASE_TARIFF) / pricePerHour);

  // Chọn mệnh giá nạp tiền nhanh (10k, 20k, 50k, 100k...)
  const handleSelectAmount = (amt: number) => {
    setIsCustomAmount(false);
    setSelectedAmount(amt);
    setSelectedMinutes(standardMinutesFor(amt));
  };

  // Thay đổi số tiền tùy chỉnh. Số phút chỉ đổi theo khi số tiền đọc được; ô trống hoặc sai thì giữ nguyên.
  const handleCustomAmountChange = (value: FieldNumber) => {
    setSelectedAmount(value);
    if (isUsableNumber(value)) setSelectedMinutes(standardMinutesFor(value));
  };

  // Thay đổi số phút tùy chỉnh
  const handleCustomMinutesChange = (value: FieldNumber) => {
    setSelectedMinutes(value);
    if (isUsableNumber(value)) setSelectedAmount(Math.round((value / 60) * BASE_TARIFF));
  };

  // Dưới mức tối thiểu thì báo lỗi, không tự nâng giá trị. Phiếu đang xử lý dở được gửi lại mà không kiểm ở đây.
  const amountError = vndAmountError(selectedAmount, MIN_SALE_LIMITS);
  const minutesFieldError = minutesError(selectedMinutes, MIN_SALE_MINUTES);

  // Bước 1: Tạo phiếu & Xử lý thanh toán
  const handleCreatePurchase = async () => {
    if (actorId == null || submitting) return;
    let draft = pendingSale?.draft;
    if (!draft) {
      if (!selectedAccount) {
        message.error('Vui lòng chọn tài khoản khách hàng để nạp giờ!');
        return;
      }
      const fieldError = amountError ?? minutesFieldError;
      if (fieldError || !isUsableNumber(selectedAmount) || !isUsableNumber(selectedMinutes)) {
        setShowErrors(true);
        message.error(fieldError ?? VND_FORMAT_MESSAGE);
        return;
      }
      draft = { accountId: selectedAccount.id, minutes: selectedMinutes, amount: selectedAmount, paymentMethod };
    }
    if (draft.minutes <= 0 || draft.amount <= 0) {
      message.error('Số phút nạp và số tiền phải lớn hơn 0!');
      return;
    }
    if (!isWholeVnd(draft.amount)) {
      message.error(WHOLE_VND_MESSAGE);
      return;
    }

    setSubmitting(true);
    try {
      const { purchase, qr, operationKey } = await submitTimePurchaseSale(actorId, draft, pendingSale?.key);

      setCreatedPurchase(purchase);
      if (!qr) {
        setStep('SUCCESS');
        message.success(
          `Đã nạp thành công ${purchase.minutes} phút chuẩn cho khách hàng ${purchase.accountName}!`
        );

        await invalidateTimePurchaseQueries(queryClient);
        onSuccess?.(purchase);
      } else {
        setQrAttempt({ key: operationKey, confirmationStarted: false });
        setVietQrData(qr);
        setStep('QR_PAYMENT');
      }
    } catch (err: unknown) {
      message.error(getApiErrorMessage(err, 'Không thể xử lý phiếu nạp giờ lúc này!'));
    } finally {
      setSubmitting(false);
    }
  };

  const handleCancelPendingSale = async () => {
    if (actorId == null || !pendingSale || submitting) return;
    setSubmitting(true);
    try {
      const purchase = await cancelTimePurchaseSale(actorId, pendingSale.key);
      if (purchase.status === 'CONFIRMED') {
        setCreatedPurchase(purchase);
        setStep('SUCCESS');
        message.info(`Phiếu #${purchase.id} đã thanh toán.`);
        onSuccess?.(purchase);
      } else {
        message.success(`Đã hủy phiếu #${purchase.id}.`);
      }
      await invalidateTimePurchaseQueries(queryClient);
    } catch (err: unknown) {
      message.error(getApiErrorMessage(err, 'Không thể hủy phiếu nạp giờ lúc này!'));
    } finally {
      setSubmitting(false);
    }
  };

  const leaveQrPayment = () => {
    setQrAttempt(null);
    setCreatedPurchase(null);
    setVietQrData(null);
    setStep('FORM');
  };

  const parkQrPayment = () => {
    if (qrAttempt && !qrAttempt.confirmationStarted) finishTimePurchaseSale(actorId, qrAttempt.key);
    leaveQrPayment();
  };

  const closeModal = () => {
    if (submitting || confirmingQr) return;
    if (step === 'QR_PAYMENT') leaveQrPayment();
    onClose();
  };

  // Bước 2: Xác nhận thanh toán VietQR
  const handleConfirmQr = async () => {
    if (!createdPurchase || confirmingQr) return;
    if (qrAttempt) setQrAttempt({ ...qrAttempt, confirmationStarted: true });
    setConfirmingQr(true);
    try {
      const confirmed = await confirmTimePurchaseWithRecovery(createdPurchase.id);
      finishTimePurchaseSale(actorId, qrAttempt?.key);
      setQrAttempt(null);
      setCreatedPurchase(confirmed);
      setStep('SUCCESS');
      message.success(
        `Đã nhận thanh toán QR và nạp ${confirmed.minutes} phút chuẩn cho ${confirmed.accountName}!`
      );

      await invalidateTimePurchaseQueries(queryClient);
      onSuccess?.(confirmed);
    } catch (err: unknown) {
      message.error(getApiErrorMessage(err, 'Không thể xác nhận thanh toán!'));
    } finally {
      setConfirmingQr(false);
    }
  };

  // In biên lai
  const handlePrint = () => {
    window.print();
  };

  return (
    <>
      <Modal
      open={open}
      onCancel={closeModal}
      footer={null}
      width={560}
      centered
      destroyOnHidden
      styles={{
        body: {
          backgroundColor: '#202332',
          padding: '28px',
          borderRadius: '24px',
          color: '#E0D8D0',
        },
        mask: {
          backdropFilter: 'blur(8px)',
          backgroundColor: 'rgba(0, 0, 0, 0.75)',
        },
      }}
    >
      {/* ========================================================= */}
      {/* STEP 1: FORM CHỌN KHÁCH & MỆNH GIÁ TIỀN                   */}
      {/* ========================================================= */}
      {step === 'FORM' && (
        <div className="space-y-5 select-none">
          {/* Header */}
          <div className="flex items-center gap-3 border-b border-mist/20 pb-4">
            <div className="w-11 h-11 rounded-xl bg-gradient-to-br from-gold/30 to-gold/10 border border-gold/40 flex items-center justify-center text-gold shadow-[0_0_16px_rgba(189,152,117,0.3)]">
              <ClockPlus className="w-6 h-6" />
            </div>
            <div>
              <h2 className="text-lg font-bold font-heading text-sand flex items-center gap-2">
                Bán giờ chơi tại quầy (Sell Time POS)
              </h2>
              <p className="text-xs text-mist">
                Nạp tiền quy đổi giờ chơi trực tiếp vào tài khoản hội viên CyberNet
              </p>
            </div>
          </div>

          {/* 1. Chọn tài khoản khách hàng */}
          <div>
            <div className="flex items-center justify-between mb-2">
              <label className="text-xs font-semibold text-mist uppercase tracking-wider flex items-center gap-1.5">
                <User className="w-3.5 h-3.5 text-gold" />
                Khách hàng nạp tiền <span className="text-danger">*</span>
              </label>

              <button
                type="button"
                onClick={() => setRegisterModalOpen(true)}
                className="text-[11px] font-bold text-gold hover:text-gold-light flex items-center gap-1 px-2.5 py-0.5 rounded-lg bg-gold/15 hover:bg-gold/25 border border-gold/30 transition-all cursor-pointer"
              >
                <UserPlus className="w-3 h-3" />
                <span>+ Hội viên mới</span>
              </button>
            </div>

            <CustomerSelect value={selectedAccountId} onChange={setSelectedAccountId} enabled={open} pricePerHour={pricePerHour} />

            {/* Thẻ tóm tắt số dư hiện tại của khách */}
            {selectedAccount && (
              <GlassCard className="mt-2.5 p-3 rounded-xl border border-gold/20 bg-midnight/80 flex items-center justify-between">
                <div>
                  <div className="text-xs font-bold text-sand">{selectedAccount.name}</div>
                  <div className="text-[11px] text-mist">{selectedAccount.phone}</div>
                </div>
                <div className="text-right">
                  <div className="text-[11px] text-mist">Số dư hiện tại</div>
                  <div className="text-xs font-bold text-gold font-mono">
                    {selectedAccount.remainingMinutes} phút (~
                    {(selectedAccount.remainingMinutes / 60).toFixed(1)}h)
                  </div>
                </div>
              </GlassCard>
            )}
          </div>

          {/* 2. Đơn giá & Khu vực máy (Dynamic Tariff) */}
          <div>
            <div className="flex items-center justify-between mb-2">
              <label className="text-xs font-semibold text-mist uppercase tracking-wider flex items-center gap-1.5">
                <Monitor className="w-3.5 h-3.5 text-gold" />
                Đơn giá nạp giờ
              </label>
              <span className="text-[11px] font-mono text-gold font-bold">
                {new Intl.NumberFormat('vi-VN').format(pricePerHour)}đ / giờ
              </span>
            </div>

            {targetComputer ? (
              <GlassCard className="p-3 rounded-xl border border-gold/30 bg-gold/10 flex items-center justify-between text-xs">
                <div className="flex items-center gap-2">
                  <Monitor className="w-4 h-4 text-gold" />
                  <div>
                    <div className="text-xs font-bold text-sand flex items-center gap-1.5">
                      <span>Máy {targetComputer.code}</span>
                      <ZoneBadge zone={targetComputer.zone} size="sm" />
                    </div>
                    <div className="text-[11px] text-mist">Đang mở nạp giờ từ sơ đồ máy</div>
                  </div>
                </div>
                <Tag color="gold" className="m-0 font-mono font-bold text-xs">
                  {new Intl.NumberFormat('vi-VN').format(pricePerHour)}đ/giờ
                </Tag>
              </GlassCard>
            ) : (
              <GlassCard className="p-3 rounded-xl border border-mist/20 bg-midnight/60 flex items-center justify-between text-xs">
                <div className="flex items-center gap-2">
                  <Coins className="w-4 h-4 text-gold" />
                  <div>
                    <div className="text-xs font-bold text-sand">Biểu phí tài khoản chuẩn</div>
                    <div className="text-[11px] text-mist">Quy đổi 10.000đ = 60 phút Standard (166.7đ/phút)</div>
                  </div>
                </div>
                <Tag color="blue" className="m-0 font-mono font-bold text-xs">
                  10.000đ/giờ
                </Tag>
              </GlassCard>
            )}
          </div>

          {/* 3. Mệnh giá nạp tiền (VNĐ) */}
          <div>
            <label className="text-xs font-semibold text-mist uppercase tracking-wider block mb-2 flex items-center gap-1.5">
              <Coins className="w-3.5 h-3.5 text-gold" />
              Số tiền nạp (VNĐ)
            </label>

            <div className="grid grid-cols-3 gap-2.5 mb-3">
              {PRESET_AMOUNTS.map((item) => {
                const isSelected = !isCustomAmount && selectedAmount === item.amount;
                // Tính số phút quy đổi theo đơn giá zone hiện tại
                const equivMins = Math.round((item.amount / pricePerHour) * 60);
                const equivHours = (equivMins / 60).toFixed(1);

                return (
                  <button
                    key={item.amount}
                    type="button"
                    onClick={() => handleSelectAmount(item.amount)}
                    className={`p-2.5 rounded-xl border text-center transition-all cursor-pointer flex flex-col items-center justify-center relative ${
                      isSelected
                        ? 'border-gold bg-gold/15 text-sand shadow-[0_0_12px_rgba(189,152,117,0.3)] ring-1 ring-gold'
                        : 'border-mist/20 bg-midnight/50 text-mist hover:border-gold/50 hover:text-sand'
                    }`}
                  >
                    {item.isPopular && (
                      <span className="absolute -top-2 right-2 bg-gradient-to-r from-gold to-warning text-midnight text-[9px] font-extrabold px-1.5 py-0.5 rounded-full shadow">
                        HOT
                      </span>
                    )}
                    <span className="font-heading font-extrabold text-xs sm:text-sm text-sand">
                      {item.label}
                    </span>
                    <span className="text-[10px] sm:text-[11px] font-mono font-bold text-gold mt-0.5">
                      {equivMins} phút (~{equivHours}h)
                    </span>
                  </button>
                );
              })}
            </div>

            {/* Khung Tùy chỉnh nếu muốn nhập số tiền khác */}
            <div className="p-3 rounded-xl bg-midnight/60 border border-mist/20">
              <div className="flex items-center justify-between mb-2">
                <span className="text-[11px] font-medium text-mist">
                  Hoặc tự nhập số tiền / số phút tùy ý:
                </span>
                <button
                  type="button"
                  onClick={() => setIsCustomAmount(!isCustomAmount)}
                  className="text-[11px] text-gold hover:underline cursor-pointer"
                >
                  {isCustomAmount ? 'Dùng gói gợi ý' : 'Nhập tự do'}
                </button>
              </div>

              <div className="grid grid-cols-2 gap-2.5">
                <div>
                  <span className="text-[10px] text-mist block mb-1">Số tiền khách đưa (VNĐ):</span>
                  <VndAmountInput
                    value={selectedAmount}
                    error={amountError}
                    showError={showErrors}
                    onChange={(val) => {
                      setIsCustomAmount(true);
                      handleCustomAmountChange(val);
                    }}
                    className="w-full rounded-lg text-xs"
                    suffix="đ"
                  />
                </div>
                <div>
                  <span className="text-[10px] text-mist block mb-1">Quy đổi số phút:</span>
                  <WholeNumberInput
                    value={selectedMinutes}
                    error={minutesFieldError}
                    showError={showErrors}
                    onChange={(val) => {
                      setIsCustomAmount(true);
                      handleCustomMinutesChange(val);
                    }}
                    className="w-full rounded-lg text-xs"
                    suffix="phút"
                  />
                </div>
              </div>
            </div>
          </div>

          {/* 4. Phương thức thanh toán */}
          <div>
            <label className="text-xs font-semibold text-mist uppercase tracking-wider block mb-2 flex items-center gap-1.5">
              <Banknote className="w-3.5 h-3.5 text-gold" />
              Phương thức thanh toán
            </label>

            <div className="grid grid-cols-2 gap-3">
              <button
                type="button"
                onClick={() => setPaymentMethod('CASH')}
                className={`h-11 rounded-xl flex items-center justify-center gap-2 border text-xs font-bold transition-all cursor-pointer ${
                  paymentMethod === 'CASH'
                    ? 'border-gold bg-gold/15 text-sand shadow-[0_0_12px_rgba(189,152,117,0.3)]'
                    : 'border-mist/20 bg-midnight/50 text-mist hover:text-sand hover:border-gold/30'
                }`}
              >
                <Banknote className="w-4 h-4 text-success" />
                Tiền mặt (Cash)
              </button>
              <button
                type="button"
                onClick={() => setPaymentMethod('QR')}
                className={`h-11 rounded-xl flex items-center justify-center gap-2 border text-xs font-bold transition-all cursor-pointer ${
                  paymentMethod === 'QR'
                    ? 'border-gold bg-gold/15 text-sand shadow-[0_0_12px_rgba(189,152,117,0.3)]'
                    : 'border-mist/20 bg-midnight/50 text-mist hover:text-sand hover:border-gold/30'
                }`}
              >
                <QrCode className="w-4 h-4 text-[#85C1DC]" />
                VietQR Napas247
              </button>
            </div>
          </div>

          {/* 5. Tóm tắt thanh toán & Quy đổi phút */}
          <GlassCard className="p-4 rounded-xl border border-mist/20 bg-midnight/90 flex items-center justify-between">
            <div className="space-y-1">
              <span className="text-xs text-mist block">
                Số tiền nạp: <strong className="text-sand font-mono">{isUsableNumber(selectedAmount) ? new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(selectedAmount) : '—'}</strong>
              </span>
              <div className="text-xs text-mist">
                Quy đổi chuẩn: <strong className="text-sand">{standardMinutes} phút Standard</strong>
              </div>
              {targetComputer && (
                <div className="text-xs text-success font-semibold flex items-center gap-1">
                  <CheckCircle2 className="w-3.5 h-3.5 text-success shrink-0" />
                  <span>
                    Ước tính tại máy {targetComputer.code} <strong className="font-mono text-sand">+{machinePlayableMinutes} phút</strong> (~{(machinePlayableMinutes / 60).toFixed(1)}h)
                  </span>
                </div>
              )}
            </div>
            <div className="text-right">
              <span className="font-heading font-extrabold text-xl text-gold font-mono block">
                +{targetComputer ? machinePlayableMinutes : standardMinutes}p
              </span>
              <span className="text-[11px] text-mist">
                {targetComputer ? 'ước tính phút chơi' : 'cộng vào tài khoản'}
              </span>
            </div>
          </GlassCard>

          {pendingSale && (
            <div className="flex items-center justify-between gap-2">
              <p role="status" className="text-xs text-gold">
                Phiếu đang xử lý cho hội viên #{pendingSale.draft.accountId} • {pendingSale.draft.amount.toLocaleString('vi-VN')} đ
              </p>
              <Button type="text" danger disabled={submitting} onClick={handleCancelPendingSale}>Hủy phiếu</Button>
            </div>
          )}
          <div className="grid grid-cols-2 gap-3 pt-2">
            <Button
              onClick={closeModal}
              disabled={submitting}
              className="h-11 rounded-xl text-xs bg-slate/40 border border-mist/25 text-sand hover:text-white cursor-pointer"
            >
              Hủy bỏ
            </Button>

            <Button
              type="primary"
              loading={submitting}
              onClick={handleCreatePurchase}
              disabled={!pendingSale && !selectedAccount}
              className="h-11 rounded-xl text-xs bg-gradient-to-r from-gold to-gold-dark hover:from-gold-light hover:to-gold text-midnight font-bold border-none shadow-[0_4px_16px_rgba(189,152,117,0.3)] cursor-pointer"
            >
              {pendingSale ? 'Tiếp tục phiếu đang xử lý' : paymentMethod === 'CASH' ? 'Thu tiền mặt & Nạp ngay' : 'Tạo mã VietQR'}
            </Button>
          </div>
        </div>
      )}

      {/* ========================================================= */}
      {/* STEP 2: MÀN HÌNH VIETQR                                  */}
      {/* ========================================================= */}
      {step === 'QR_PAYMENT' && vietQrData && createdPurchase && (
        <div className="space-y-5 text-center select-none">
          <div className="border-b border-mist/20 pb-3">
            <Tag color="cyan" className="font-bold text-xs px-2.5 py-0.5 rounded-full mb-1">
              VietQR Chuyển Khoản Nhanh 24/7
            </Tag>
            <h2 className="text-base font-bold font-heading text-sand">
              Quét mã để nạp {createdPurchase.minutes} phút
            </h2>
            <p className="text-xs text-mist">
              Khách hàng: <strong className="text-sand">{createdPurchase.accountName}</strong> (
              {createdPurchase.accountPhone})
            </p>
          </div>

          {/* Khung chứa ảnh QR */}
          <div className="bg-white p-4 rounded-2xl max-w-[260px] mx-auto shadow-[0_4px_24px_rgba(0,0,0,0.5)]">
            <img
              src={vietQrData.qrUrl}
              alt="VietQR Napas247"
              className="w-full h-auto aspect-square object-contain"
            />
          </div>

          {/* Chi tiết chuyển khoản */}
          <GlassCard className="p-3.5 rounded-xl border border-mist/20 text-xs text-mist space-y-1.5 max-w-sm mx-auto">
            <div className="flex justify-between">
              <span>Số tiền:</span>
              <strong className="text-gold font-mono text-sm">
                {new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(
                  createdPurchase.amount
                )}
              </strong>
            </div>
            <div className="flex justify-between">
              <span>Nội dung CK:</span>
              <strong className="text-sand font-mono">{vietQrData.content}</strong>
            </div>
          </GlassCard>

          {/* Nút hành động */}
          <div className="grid grid-cols-2 gap-3 pt-2">
            <Button
              onClick={parkQrPayment}
              disabled={confirmingQr}
              className="h-11 rounded-xl text-xs bg-slate/40 border border-mist/25 text-sand cursor-pointer"
            >
              {qrAttempt && !qrAttempt.confirmationStarted ? 'Để sau' : 'Quay lại'}
            </Button>

            <Button
              type="primary"
              loading={confirmingQr}
              onClick={handleConfirmQr}
              icon={<CheckCircle2 className="w-4 h-4 text-midnight" />}
              className="h-11 rounded-xl text-xs bg-gradient-to-r from-gold to-gold-dark hover:from-gold-light hover:to-gold text-midnight font-bold border-none shadow-[0_4px_16px_rgba(189,152,117,0.3)] cursor-pointer"
            >
              Khách đã chuyển khoản
            </Button>
          </div>
        </div>
      )}

      {/* ========================================================= */}
      {/* STEP 3: BIÊN LAI NẠP TIỀN THÀNH CÔNG (RECEIPT)           */}
      {/* ========================================================= */}
      {step === 'SUCCESS' && createdPurchase && (
        <div className="space-y-5 select-none">
          {/* Huy hiệu thành công */}
          <div className="text-center pt-2">
            <div className="w-14 h-14 rounded-full bg-success/20 text-success border border-success/40 flex items-center justify-center mx-auto mb-3 shadow-[0_0_20px_rgba(76,175,80,0.3)]">
              <CheckCircle2 className="w-8 h-8" />
            </div>
            <h2 className="text-lg font-bold font-heading text-sand">Nạp Tiền Thành Công!</h2>
            <p className="text-xs text-mist mt-0.5">
              Hệ thống đã quy đổi và cập nhật số dư thời gian vào tài khoản khách hàng.
            </p>
          </div>

          {/* Thẻ Biên Lai Thu Ngân */}
          <div className="p-5 rounded-2xl bg-midnight/90 border border-gold/30 shadow-[0_4px_24px_rgba(0,0,0,0.4)] relative overflow-hidden">
            <div className="absolute top-0 left-0 right-0 h-1 bg-gradient-to-r from-gold via-sand to-gold" />

            <div className="flex items-center justify-between pb-3 border-b border-mist/20 mb-3">
              <span className="font-mono text-xs text-mist">
                PHIẾU NẠP: <strong className="text-sand">#TP-{createdPurchase.id}</strong>
              </span>
              <Tag
                variant="filled"
                className="m-0 text-[11px] font-bold px-2 py-0.5 rounded bg-success/20 text-success border border-success/30 flex items-center gap-1"
              >
                <ShieldCheck className="w-3.5 h-3.5" />
                ĐÃ HOÀN TẤT
              </Tag>
            </div>

            <div className="space-y-2 text-xs text-mist">
              <div className="flex justify-between">
                <span>Khách hàng:</span>
                <strong className="text-sand">{createdPurchase.accountName}</strong>
              </div>
              <div className="flex justify-between">
                <span>Số điện thoại:</span>
                <strong className="text-sand font-mono">{createdPurchase.accountPhone}</strong>
              </div>
              {createdPurchase.appliedPricePerHour != null && (
                <div className="flex justify-between">
                  <span>Đơn giá phiên:</span>
                  <strong className="text-sand">
                    {new Intl.NumberFormat('vi-VN').format(createdPurchase.appliedPricePerHour)}đ/h
                  </strong>
                </div>
              )}
              <div className="flex justify-between">
                <span>Số phút chuẩn Standard:</span>
                <strong className="text-sand font-mono">
                  +{createdPurchase.minutes} phút
                </strong>
              </div>
              {createdPurchase.appliedSessionId != null && createdPurchase.appliedMachineMinutes != null && (
                <div className="flex justify-between text-success">
                  <span>Đã gia hạn phiên #{createdPurchase.appliedSessionId}</span>
                  <strong className="font-mono font-bold">
                    +{createdPurchase.appliedMachineMinutes} phút
                  </strong>
                </div>
              )}
              <div className="flex justify-between">
                <span>Số tiền thanh toán:</span>
                <strong className="text-gold font-bold font-mono text-sm">
                  {new Intl.NumberFormat('vi-VN', { style: 'currency', currency: 'VND' }).format(
                    createdPurchase.amount
                  )}
                </strong>
              </div>
              <div className="flex justify-between">
                <span>Phương thức:</span>
                <strong className="text-sand">
                  {createdPurchase.paymentMethod === 'QR' ? 'VietQR Napas247' : 'Tiền mặt (Cash)'}
                </strong>
              </div>
              {createdPurchase.confirmedByStaffName && (
                <div className="flex justify-between">
                  <span>Nhân viên thu ngân:</span>
                  <strong className="text-sand">{createdPurchase.confirmedByStaffName}</strong>
                </div>
              )}
              <div className="flex justify-between pt-2 border-t border-mist/15 text-[11px]">
                <span>Thời gian:</span>
                <span className="font-mono">
                  {dayjs(createdPurchase.confirmedAt || createdPurchase.createdAt).format(
                    'DD/MM/YYYY HH:mm:ss'
                  )}
                </span>
              </div>
            </div>
          </div>

          {/* Action buttons */}
          <div className="grid grid-cols-2 gap-3 pt-2">
            <Button
              icon={<Printer className="w-4 h-4" />}
              onClick={handlePrint}
              className="h-11 rounded-xl text-xs bg-slate/40 border border-mist/25 text-sand hover:text-white cursor-pointer"
            >
              In biên lai
            </Button>

            <Button
              type="primary"
              onClick={onClose}
              className="h-11 rounded-xl text-xs bg-gradient-to-r from-gold to-gold-dark hover:from-gold-light hover:to-gold text-midnight font-bold border-none shadow-[0_4px_16px_rgba(189,152,117,0.3)] cursor-pointer"
            >
              Hoàn tất
            </Button>
          </div>
        </div>
      )}
    </Modal>

    {/* Modal Đăng Ký Hội Viên Mới Tại Quầy */}
    <RegisterCustomerModal
      open={registerModalOpen}
      onCancel={() => setRegisterModalOpen(false)}
      onSuccess={(newAccount) => {
        setSelectedAccountId(newAccount.id);
        setRegisterModalOpen(false);
      }}
    />
  </>
  );
};
