import { axiosClient } from './axiosClient';
import type {
  ComputerResponse,
  GetComputersParams,
  CreateComputerRequest,
  ComputerStatus,
  UpdateComputerRequest,
} from '@/types/computer';
import type { PageResponse } from '@/types/item';

export const computerApi = {
  async getAvailableComputers(): Promise<ComputerResponse[]> {
    const first = await computerApi.getComputers({ status: 'AVAILABLE', page: 0, size: 100, sort: 'id,asc' });
    const content = [...first.content];
    for (let page = 1; page < first.totalPages; page++) {
      content.push(...(await computerApi.getComputers({ status: 'AVAILABLE', page, size: 100, sort: 'id,asc' })).content);
    }
    return content;
  },
  async getAllComputers(signal?: AbortSignal): Promise<PageResponse<ComputerResponse>> {
    const first = await computerApi.getComputers({ page: 0, size: 100, sort: 'id,asc' }, signal);
    const content = [...first.content];
    for (let page = 1; page < first.totalPages; page++) {
      const next = await computerApi.getComputers({ page, size: 100, sort: 'id,asc' }, signal);
      content.push(...next.content);
    }
    return { ...first, content };
  },
  /**
   * Lấy danh sách máy trạm có hỗ trợ lọc theo status, zone, keyword
   * Endpoint: GET /api/computers
   */
  getComputers(params: GetComputersParams = {}, signal?: AbortSignal): Promise<PageResponse<ComputerResponse>> {
    return axiosClient.get('/api/computers', { params, signal });
  },

  /**
   * Lấy chi tiết thông tin một máy trạm theo ID
   * Endpoint: GET /api/computers/{id}
   */
  getComputerById(id: number): Promise<ComputerResponse> {
    return axiosClient.get(`/api/computers/${id}`);
  },

  /**
   * Tạo máy trạm mới (ADMIN)
   * Endpoint: POST /api/computers
   */
  createComputer(data: CreateComputerRequest): Promise<ComputerResponse> {
    return axiosClient.post('/api/computers', data);
  },

  /**
   * Cập nhật máy trạm (đổi trạng thái, khu vực, giá) (ADMIN)
   * Endpoint: PUT /api/computers/{id}
   */
  updateComputer(
    id: number,
    data: UpdateComputerRequest | Partial<Omit<ComputerResponse, 'id'>>
  ): Promise<ComputerResponse> {
    return axiosClient.put(`/api/computers/${id}`, data);
  },

  /**
   * Chỉ đổi trạng thái: bảo trì hoặc sẵn sàng. Không gửi giá, nên không ghi đè giá mới (ADMIN / STAFF)
   * Endpoint: PATCH /api/computers/{id}/status
   */
  updateComputerStatus(id: number, status: ComputerStatus): Promise<ComputerResponse> {
    return axiosClient.patch(`/api/computers/${id}/status`, { status });
  },

  /**
   * Xóa máy trạm (ADMIN)
   * Endpoint: DELETE /api/computers/{id}
   */
  deleteComputer(id: number): Promise<void> {
    return axiosClient.delete(`/api/computers/${id}`);
  },
};
