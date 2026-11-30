import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { computerApi } from '@/api/computerApi';
import { sessionApi } from '@/api/sessionApi';
import type { SessionResponse } from '@/types/auth';
import type { FloorMapComputerItem } from '@/types/computer';

interface UseFloorMapOptions {
  statusFilter?: string;
  zoneFilter?: string;
  searchKeyword?: string;
}

export const useFloorMap = ({
  statusFilter = 'ALL',
  zoneFilter = 'ALL',
  searchKeyword = '',
}: UseFloorMapOptions = {}) => {
  // Gọi song song danh sách máy trạm và các phiên chơi đang ACTIVE
  const {
    data,
    isLoading,
    isFetching,
    isError,
    refetch,
  } = useQuery({
    queryKey: ['staff-floormap-data'],
    queryFn: async ({ signal }) => {
      const [{ content: computers }, activeSessions] = await Promise.all([
        computerApi.getAllComputers(signal),
        sessionApi.getAllActiveSessions(signal),
      ]);

      const sessionsByComputer = new Map<number, SessionResponse>();
      for (const session of activeSessions) {
        const current = sessionsByComputer.get(session.computerId);
        if (!current || current.id < session.id) sessionsByComputer.set(session.computerId, session);
      }
      return computers.map<FloorMapComputerItem>((computer) => ({
        ...computer,
        activeSession: sessionsByComputer.get(computer.id) ?? null,
      }));
    },
    refetchInterval: 10000, // 10s polling theo thỏa thuận MVP
  });

  const allComputers = useMemo(() => data ?? [], [data]);

  // Thống kê tổng hợp số lượng máy (Dynamic theo mọi khu vực)
  const stats = useMemo(() => {
    let availableCount = 0;
    let inUseCount = 0;
    let maintenanceCount = 0;
    let vipCount = 0;
    let standardCount = 0;
    const zoneCounts: Record<string, number> = {};

    for (const c of allComputers) {
      if (c.status === 'AVAILABLE') availableCount++;
      else if (c.status === 'IN_USE') inUseCount++;
      else if (c.status === 'MAINTENANCE') maintenanceCount++;

      const z = (c.zone || 'STANDARD').toUpperCase();
      zoneCounts[z] = (zoneCounts[z] || 0) + 1;

      if (z === 'VIP') vipCount++;
      else if (z === 'STANDARD') standardCount++;
    }

    return {
      total: allComputers.length,
      availableCount,
      inUseCount,
      maintenanceCount,
      vipCount,
      standardCount,
      zoneCounts,
    };
  }, [allComputers]);

  // Danh sách các mã Zone duy nhất đang có máy
  const uniqueZones = useMemo(() => {
    const set = new Set<string>();
    for (const c of allComputers) {
      if (c.zone) set.add(c.zone.toUpperCase());
    }
    return Array.from(set);
  }, [allComputers]);

  // Lọc máy theo status, zone và từ khóa tìm kiếm (Client-side mượt mà)
  const filteredComputers = useMemo(() => {
    return allComputers.filter((item) => {
      // 1. Lọc theo trạng thái máy
      if (statusFilter !== 'ALL' && item.status !== statusFilter) {
        return false;
      }

      // 2. Lọc theo khu vực (Zone) - Case-insensitive match
      if (zoneFilter !== 'ALL' && (item.zone || '').toUpperCase() !== zoneFilter.toUpperCase()) {
        return false;
      }

      // 3. Lọc theo từ khóa tìm kiếm (mã máy, tên khách, SĐT)
      if (searchKeyword.trim()) {
        const term = searchKeyword.trim().toLowerCase();
        const matchCode = item.code.toLowerCase().includes(term);
        const matchCustomerName =
          item.activeSession?.accountName?.toLowerCase().includes(term) || false;
        const matchCustomerPhone =
          item.activeSession?.accountPhone?.toLowerCase().includes(term) || false;

        return matchCode || matchCustomerName || matchCustomerPhone;
      }

      return true;
    });
  }, [allComputers, statusFilter, zoneFilter, searchKeyword]);

  return {
    computers: filteredComputers,
    allComputers,
    stats,
    uniqueZones,
    isLoading,
    isFetching,
    isError,
    refetch,
  };
};
