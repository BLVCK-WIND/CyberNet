import { useSyncExternalStore } from 'react';
import type { QueryClient } from '@tanstack/react-query';
import { orderApi } from '@/api/orderApi';
import { timePurchaseApi } from '@/api/timePurchaseApi';
import type { CreateTimePurchaseRequest } from '@/types/timePurchase';
import { invalidateAccountQueries } from '@/utils/accountQueries';
import { isWholeVnd, WHOLE_VND_MESSAGE } from '@/utils/vndAmount';

interface SaleAttempt {
  key: string;
  draft: CreateTimePurchaseRequest;
}

const saleEvent = 'pos:time-purchase-change';
const storageKey = (actorId: number) => `pos:time-purchase:${actorId}`;

function savedAttempt(actorId?: number) {
  if (actorId == null) return null;
  try {
    return window.sessionStorage.getItem(storageKey(actorId));
  } catch {
    return null;
  }
}

function subscribe(listener: () => void) {
  window.addEventListener(saleEvent, listener);
  return () => window.removeEventListener(saleEvent, listener);
}

function parseAttempt(snapshot: string | null): SaleAttempt | null {
  if (!snapshot) return null;
  try {
    return JSON.parse(snapshot) as SaleAttempt;
  } catch {
    return null;
  }
}

export function usePendingTimePurchase(actorId?: number) {
  const snapshot = useSyncExternalStore(subscribe, () => savedAttempt(actorId), () => null);
  return parseAttempt(snapshot);
}

export function invalidateTimePurchaseQueries(client: QueryClient) {
  const queries = ['staff-recent-time-purchases', 'staff-floormap-data',
    'staff-quick-status-stats', 'staff-active-sessions-lookup'];
  return Promise.all([
    invalidateAccountQueries(client),
    ...queries.map((key) => client.invalidateQueries({ queryKey: [key] })),
  ]);
}

function saveAttempt(actorId: number, attempt: SaleAttempt | null) {
  const key = storageKey(actorId);
  if (attempt) window.sessionStorage.setItem(key, JSON.stringify(attempt));
  else window.sessionStorage.removeItem(key);
  window.dispatchEvent(new Event(saleEvent));
}

export function finishTimePurchaseSale(actorId: number | undefined, operationKey: string | undefined) {
  if (actorId != null && operationKey && parseAttempt(savedAttempt(actorId))?.key === operationKey) {
    saveAttempt(actorId, null);
  }
}

function createOperationKey() {
  // getRandomValues is also available when testing over a local HTTP LAN origin.
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (value) => value.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

export async function confirmTimePurchaseWithRecovery(id: number) {
  try {
    return await timePurchaseApi.confirmTimePurchase(id);
  } catch (error) {
    const current = await timePurchaseApi.getTimePurchaseById(id).catch(() => null);
    if (current?.status === 'CONFIRMED') return current;
    throw error;
  }
}

// A refused or lost cancel is read back: the purchase may have been confirmed by another cashier first,
// or cancelled before the response was lost. Only a purchase that is still pending reports the error.
export async function cancelTimePurchaseWithRecovery(id: number) {
  try {
    return await timePurchaseApi.cancelTimePurchase(id);
  } catch (error) {
    const current = await timePurchaseApi.getTimePurchaseById(id).catch(() => null);
    if (!current || current.status === 'PENDING_PAYMENT') throw error;
    return current;
  }
}

async function createOrReadPurchase(actorId: number, attempt: SaleAttempt) {
  try {
    return await timePurchaseApi.createTimePurchase(attempt.draft, attempt.key);
  } catch (error) {
    const status = (error as { status?: number } | null)?.status;
    if (status === 400 || status === 404) finishTimePurchaseSale(actorId, attempt.key);
    throw error;
  }
}

export async function cancelTimePurchaseSale(actorId: number, operationKey: string) {
  const attempt = parseAttempt(savedAttempt(actorId));
  if (attempt?.key !== operationKey) {
    throw new Error('Trạng thái giao dịch đã thay đổi. Vui lòng kiểm tra lại trước khi tiếp tục.');
  }
  let purchase = await createOrReadPurchase(actorId, attempt);
  if (purchase.status === 'PENDING_PAYMENT') {
    purchase = await cancelTimePurchaseWithRecovery(purchase.id);
  }
  finishTimePurchaseSale(actorId, attempt.key);
  return purchase;
}

export async function submitTimePurchaseSale(
  actorId: number, draft: CreateTimePurchaseRequest, resumeKey?: string,
) {
  const pending = parseAttempt(savedAttempt(actorId));
  if (pending?.key !== resumeKey) {
    throw new Error('Trạng thái giao dịch đã thay đổi. Vui lòng kiểm tra lại trước khi tiếp tục.');
  }
  const attempt = pending ?? { key: createOperationKey(), draft };
  if (!isWholeVnd(attempt.draft.amount)) throw new Error(WHOLE_VND_MESSAGE);
  if (!pending) saveAttempt(actorId, attempt);

  const purchase = await createOrReadPurchase(actorId, attempt);
  if (purchase.status === 'CANCELLED') {
    finishTimePurchaseSale(actorId, attempt.key);
    throw new Error('Phiếu nạp này đã được hủy. Bạn có thể bắt đầu giao dịch mới.');
  }
  if (purchase.status === 'CONFIRMED') {
    finishTimePurchaseSale(actorId, attempt.key);
    return { purchase };
  }
  if (purchase.paymentMethod === 'QR') {
    const qr = await orderApi.generateTimePurchaseVietQR(purchase.id);
    return { purchase, qr, operationKey: attempt.key };
  }
  const confirmed = await confirmTimePurchaseWithRecovery(purchase.id);
  finishTimePurchaseSale(actorId, attempt.key);
  return { purchase: confirmed };
}
