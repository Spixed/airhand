import { MorphIcon as BaseMorphIcon, type MorphIconProps as BaseMorphIconProps } from "morphicons/react";

export type MorphIconProps = BaseMorphIconProps;

/**
 * 矢量线段连续变形图标（基于 morphicons/react + lucide IconNode 矢量数据）。
 * 默认使用 snappy 弹簧、strokeWidth=1.6 并遵从系统 prefers-reduced-motion。
 */
export function MorphIcon({
  spring = "snappy",
  strokeWidth = 1.6,
  reducedMotion = "user",
  size = 16,
  ...rest
}: MorphIconProps) {
  return (
    <BaseMorphIcon
      spring={spring}
      strokeWidth={strokeWidth}
      reducedMotion={reducedMotion}
      size={size}
      {...rest}
    />
  );
}
