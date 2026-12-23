// VND has no minor unit: the server rejects 10000.50 for every payment method.
export const WHOLE_VND_MESSAGE = 'Số tiền phải là số nguyên VNĐ, không có phần lẻ.';

export function isWholeVnd(amount: number) {
  return Number.isSafeInteger(amount);
}
