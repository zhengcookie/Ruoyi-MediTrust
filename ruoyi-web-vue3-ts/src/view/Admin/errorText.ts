/**
 * 管理台接口错误的可读提示。
 *
 * 管理台复用 RuoYi 自带的 /system/** 接口，它们用 @PreAuthorize 校验菜单权限；
 * 医疗管理员角色（sys_role.role_key = 'admin'）在干净库上默认没有 sys_role_menu 授权，
 * 最容易撞到的就是 403。这里把 403/401 翻译成「该执行哪个脚本」，
 * 而不是让页面只剩一张空表格。
 */
export function describeAdminApiError(error: unknown, permission: string): string {
  const err = error as { response?: { status?: number }; message?: string } | null
  const status = err?.response?.status
  if (status === 403) {
    return (
      '当前账号缺少 ' +
      permission +
      ' 权限（后端 403）。请执行 HRIP_Backend_match/sql/upgrade_t4_admin_menu.sql 给 admin 角色授权后重新登录。'
    )
  }
  if (status === 401) {
    return '会话已失效，请重新登录。'
  }
  return err?.message || '接口调用失败，请查看浏览器控制台。'
}
