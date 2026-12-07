import { axiosClient } from './axiosClient';
import type { CreateOrderRequest, OrderResponse, OrderStatus, OrderSummary, PaymentMethod, VietQrResponse } from '@/types/order';
import type { PageResponse } from '@/types/item';

export interface GetOrdersParams {
  page?: number;
  size?: number;
  sort?: string;
}

export interface SearchOrdersParams extends GetOrdersParams {
  status?: OrderStatus;
  paymentMethod?: PaymentMethod;
  keyword?: string;
  computerCode?: string;
  customerPhone?: string;
  fromDate?: string;
  toDate?: string;
  minAmount?: number;
  maxAmount?: number;
}

export const orderApi = {
  getSummary(signal?: AbortSignal): Promise<OrderSummary> {
    return axiosClient.get('/api/orders/summary', { signal });
  },
  searchOrders(params: SearchOrdersParams = {}, signal?: AbortSignal): Promise<PageResponse<OrderResponse>> {
    return axiosClient.get('/api/orders/search', { params, signal });
  },
  /**
   * Tạo đơn đặt món / dịch vụ mới
   * Endpoint: POST /api/orders
   */
  createOrder(data: CreateOrderRequest, idempotencyKey: string): Promise<OrderResponse> {
    return axiosClient.post('/api/orders', data, { headers: { 'Idempotency-Key': idempotencyKey } });
  },

  /**
   * Lấy lịch sử đơn hàng theo phiên của khách (IDOR protected)
   * Endpoint: GET /api/orders/session/{sessionId}
   */
  getOrdersBySession(
    sessionId: number,
    params: GetOrdersParams = { page: 0, size: 20 }
  ): Promise<PageResponse<OrderResponse>> {
    return axiosClient.get(`/api/orders/session/${sessionId}`, { params });
  },

  /**
   * Lấy lịch sử tất cả đơn hàng của khách hàng đang đăng nhập (hỗ trợ cả đơn có phiên và máy trống)
   * Endpoint: GET /api/orders/my-orders
   */
  getMyOrders(params: GetOrdersParams = { page: 0, size: 30 }): Promise<PageResponse<OrderResponse>> {
    return axiosClient.get('/api/orders/my-orders', { params });
  },

  /**
   * Lấy danh sách đơn hàng lọc theo status (dành cho Staff / Admin)
   * Endpoint: GET /api/orders?status={status}&page={page}&size={size}
   */
  getOrders(params: {
    status?: string;
    page?: number;
    size?: number;
    sort?: string;
  } = {}): Promise<PageResponse<OrderResponse>> {
    return axiosClient.get('/api/orders', { params });
  },

  generateVietQR(orderId: number): Promise<VietQrResponse> {
    return axiosClient.get(`/api/orders/${orderId}/vietqr`);
  },

  generateTimePurchaseVietQR(purchaseId: number): Promise<VietQrResponse> {
    return axiosClient.get(`/api/time-purchases/${purchaseId}/vietqr`);
  },

  /**
   * Khách hàng xác nhận đã chuyển khoản VietQR
   * Endpoint: PATCH /api/orders/{id}/notify-transferred
   */
  notifyTransferred(id: number): Promise<OrderResponse> {
    return axiosClient.patch(`/api/orders/${id}/notify-transferred`);
  },

  /**
   * Xác nhận đơn hàng (Dành cho Thu ngân / Staff / Admin)
   * Staff ID được Backend trích xuất an toàn từ JWT Token
   * Endpoint: PATCH /api/orders/{id}/confirm
   */
  confirmOrder(id: number): Promise<OrderResponse> {
    return axiosClient.patch(`/api/orders/${id}/confirm`);
  },

  /**
   * Hủy đơn hàng
   * Endpoint: PATCH /api/orders/{id}/cancel
   */
  cancelOrder(id: number): Promise<OrderResponse> {
    return axiosClient.patch(`/api/orders/${id}/cancel`);
  },
};
