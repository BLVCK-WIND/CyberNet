import React from 'react';
import { Badge } from 'antd';
import { ShoppingBag } from 'lucide-react';
import { useAuthStore } from '@/store/authStore';
import { useCartStore } from '@/store/cartStore';
import { usePendingCheckout } from '../hooks/usePendingCheckout';

export const FloatingCartButton: React.FC = () => {
  const { getTotalCount, setIsOpen } = useCartStore();
  const accountId = useAuthStore((state) => state.user?.id);
  const pendingCheckout = usePendingCheckout(accountId);
  const totalCount = getTotalCount();
  const pendingLabel = pendingCheckout?.rejected ? 'Lượt đặt bị từ chối' : 'Lượt đặt đang chờ';

  if (totalCount === 0 && !pendingCheckout) return null;

  return (
    <div className="fixed bottom-18 sm:bottom-12 right-5 sm:right-6 z-40 animate-slide-up">
      <Badge
        count={pendingCheckout ? 0 : totalCount}
        overflowCount={99}
        color="#EF5350"
        offset={[-4, 4]}
      >
        <button
          type="button"
          onClick={() => setIsOpen(true)}
          className={`h-14 rounded-full bg-gold text-midnight shadow-xl shadow-gold/30 flex items-center justify-center hover:scale-105 active:scale-95 transition-all duration-200 cursor-pointer animate-pulse-gold border-2 border-midnight ${pendingCheckout ? 'gap-2 px-4' : 'w-14'}`}
          aria-label={pendingCheckout ? `Mở ${pendingLabel.toLowerCase()}` : `Giỏ hàng có ${totalCount} món`}
        >
          <ShoppingBag className="w-6 h-6 text-midnight stroke-[2.2]" />
          {pendingCheckout && <span className="text-sm font-semibold">{pendingLabel}</span>}
        </button>
      </Badge>
    </div>
  );
};

export default FloatingCartButton;
