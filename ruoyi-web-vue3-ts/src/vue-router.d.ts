// 扩展vue-router类型声明：这里只做 interface 声明合并（如 RouteMeta）。
// RouteLocationRaw / RouteRecordName 等是 type alias，不能用 module augmentation 重声明，
// 否则在旧 ambient shim 并存时会造成类型冲突/遮蔽 vue-router 的 value 导出（曾致 useRoute/useRouter TS2305）。
import "vue-router";

declare module "vue-router" {
  interface RouteMeta {
    // 添加你的路由元字段类型
    title?: string;
    icon?: string;
    hidden?: boolean;
  }
}
