import { createBrowserRouter, Navigate } from 'react-router-dom';
import { RouteErrorBoundary } from '@/components/common/ErrorBoundary';
import { ProtectedRoute } from '@/features/auth/ProtectedRoute';
import { CustomerLoginRedirect } from '@/features/auth/CustomerLoginRedirect';
import { RoleGuard } from '@/features/auth/RoleGuard';
import {
  CustomerLoginPage,
  CustomerDashboardPage,
  CustomerMenuPage,
  CustomerOrderHistoryPage,
  CustomerLayout,
  StaffLayout,
  AdminLayout,
  AdminDashboardPage,
  ZoneManagerPage,
  ManageComputersPage,
  ManageItemsPage,
  ManageAccountsPage,
  RevenueReportsPage,
  ComputerUsageReportPage,
  StaffLoginPage,
  StaffDashboardPage,
  FloorMapPage,
  StaffOrderQueuePage,
  SellTimePage,
  SessionManagerPage,
  AccountManagerPage,
  NotFoundPage,
} from './lazyPages';

export const router = createBrowserRouter([
  {
    path: '/',
    errorElement: <RouteErrorBoundary />,
    element: <CustomerLoginRedirect />,
  },
  {
    path: '/customer/login',
    errorElement: <RouteErrorBoundary />,
    element: <CustomerLoginPage />,
  },
  {
    path: '/customer',
    element: <ProtectedRoute redirectPath="/customer/login" />,
    errorElement: <RouteErrorBoundary />,
    children: [
      {
        element: (
          <RoleGuard allowedRoles={['CUSTOMER']}>
            <CustomerLayout />
          </RoleGuard>
        ),
        children: [
          {
            path: '',
            element: <Navigate to="/customer/dashboard" replace />,
          },
          {
            path: 'dashboard',
            element: <CustomerDashboardPage />,
          },
          {
            path: 'menu',
            element: <CustomerMenuPage />,
          },
          {
            path: 'orders',
            element: <CustomerOrderHistoryPage />,
          },
        ],
      },
    ],
  },
  {
    path: '/staff/login',
    errorElement: <RouteErrorBoundary />,
    element: <StaffLoginPage />,
  },
  {
    path: '/staff',
    element: <ProtectedRoute redirectPath="/staff/login" />,
    errorElement: <RouteErrorBoundary />,
    children: [
      {
        element: (
          <RoleGuard allowedRoles={['STAFF', 'ADMIN']}>
            <StaffLayout />
          </RoleGuard>
        ),
        children: [
          {
            path: '',
            element: <Navigate to="/staff/dashboard" replace />,
          },
          {
            path: 'dashboard',
            element: <StaffDashboardPage />,
          },
          {
            path: 'floormap',
            element: <FloorMapPage />,
          },
          {
            path: 'orders',
            element: <StaffOrderQueuePage />,
          },
          {
            path: 'sell-time',
            element: <SellTimePage />,
          },
          {
            path: 'sessions',
            element: <SessionManagerPage />,
          },
          {
            path: 'accounts',
            element: <AccountManagerPage />,
          },
        ],
      },
    ],
  },
  {
    path: '/admin',
    element: <ProtectedRoute redirectPath="/staff/login" />,
    errorElement: <RouteErrorBoundary />,
    children: [
      {
        element: (
          <RoleGuard allowedRoles={['ADMIN']}>
            <AdminLayout />
          </RoleGuard>
        ),
        children: [
          {
            path: '',
            element: <Navigate to="/admin/dashboard" replace />,
          },
          {
            path: 'dashboard',
            element: <AdminDashboardPage />,
          },
          {
            path: 'computers',
            element: <ManageComputersPage />,
          },
          {
            path: 'zones',
            element: <ZoneManagerPage />,
          },
          {
            path: 'items',
            element: <ManageItemsPage />,
          },
          {
            path: 'accounts',
            element: <ManageAccountsPage />,
          },
          {
            path: 'reports',
            element: <Navigate to="/admin/reports/revenue" replace />,
          },
          {
            path: 'reports/revenue',
            element: <RevenueReportsPage />,
          },
          {
            path: 'reports/computers',
            element: <ComputerUsageReportPage />,
          },
        ],
      },
    ],
  },
  {
    path: '*',
    element: <NotFoundPage />,
  },
]);
