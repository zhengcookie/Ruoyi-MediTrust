package com.ruoyi.system.service;

import com.ruoyi.system.domain.MedicalActor;

/**
 * 认证主体（sys_user）到医疗执行者（{@link MedicalActor}）的唯一解析入口。
 *
 * <p>issue #61 的单缝：业务代码不再自行拼「取用户 ID + 查档案 + 查角色」，
 * 也不再相信请求参数或 token 载荷里的身份字段。解析失败一律 fail-closed（抛 401/403），
 * 绝不允许「查不到就按姓名挑一个」这种降级。
 */
public interface MedicalActorResolver {

    /**
     * 当前请求的执行者。
     *
     * @throws com.ruoyi.common.exception.ServiceException 401 无认证上下文；403 档案缺失/不完整/停用/角色冲突/未完成链上绑定
     */
    MedicalActor current();

    /**
     * 按认证主体解析执行者（供登录适配器等已持有 sysUserId 的场景使用，规则与 {@link #current()} 完全一致）。
     *
     * @param sysUserId 认证主体 ID
     */
    MedicalActor resolve(Long sysUserId);

    /**
     * 认证阶段用：把「历史医疗登录名」（{@code info.name} 受控回填的别名）解析成认证主体。
     *
     * <p>只用于定位 sys_user，<b>绝不参与授权</b>；未命中、重名（唯一索引外的人工数据）或档案停用一律返回 null，
     * 由登录流程按「用户名或密码错误」处理，不泄露账号存在性。
     *
     * @param legacyLoginName 用户输入的历史登录名
     * @return 认证主体 ID；无法唯一确定时为 null
     */
    Long resolveSysUserIdByLegacyLoginName(String legacyLoginName);
}
