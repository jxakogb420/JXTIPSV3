import React from 'react';
import {
  Activity,
  AlertTriangle,
  ArrowLeft,
  BarChart3,
  BellRing,
  Bookmark,
  Calendar,
  CheckCircle2,
  CreditCard,
  Flag,
  Gauge,
  Gavel,
  History,
  KeyRound,
  LayoutDashboard,
  Menu,
  Radar,
  RefreshCw,
  Search,
  ShieldAlert,
  Trash2,
  TrendingUp,
  Tv,
  Wallet,
  X,
  Zap
} from 'lucide-react';

export interface IconProps {
  size?: number;
  color?: string;
}

export const Style: React.FC<IconProps> = ({ size = 18, color = 'currentColor' }) => (
  <CreditCard size={size} color={color} />
);
export const FlagIcon: React.FC<IconProps> = ({ size = 18, color = 'currentColor' }) => (
  <Flag size={size} color={color} />
);
export { FlagIcon as Flag };
export const SportsSoccer: React.FC<IconProps> = ({ size = 18, color = 'currentColor' }) => (
  <Activity size={size} color={color} />
);
export const Bolt: React.FC<IconProps> = ({ size = 18, color = 'currentColor' }) => (
  <Zap size={size} color={color} />
);
export const WarningAmber: React.FC<IconProps> = ({ size = 18, color = 'currentColor' }) => (
  <AlertTriangle size={size} color={color} />
);
export const Close: React.FC<IconProps> = ({ size = 18, color = 'currentColor' }) => (
  <X size={size} color={color} />
);
export const Speed: React.FC<IconProps> = ({ size = 18, color = 'currentColor' }) => (
  <Gauge size={size} color={color} />
);

export {
  ArrowLeft,
  BarChart3,
  BellRing,
  Bookmark,
  Calendar,
  CheckCircle2,
  Gavel,
  History,
  KeyRound,
  LayoutDashboard,
  Menu,
  Radar,
  RefreshCw,
  Search,
  ShieldAlert,
  Trash2,
  TrendingUp,
  Tv,
  Wallet
};
