package com.ruoyi.common.constant;

/**
 * 用户常量信息
 * 
 * @author ruoyi
 */
public class UserConstants
{
    /**
     * 平台内系统用户的唯一标志
     */
    public static final String SYS_USER = "SYS_USER";

    /** 正常状态 */
    public static final String NORMAL = "0";

    /** 异常状态 */
    public static final String EXCEPTION = "1";

    /** 用户封禁状态 */
    public static final String USER_DISABLE = "1";

    /** 角色封禁状态 */
    public static final String ROLE_DISABLE = "1";

    /** 部门正常状态 */
    public static final String DEPT_NORMAL = "0";

    /** 部门停用状态 */
    public static final String DEPT_DISABLE = "1";

    /** 字典正常状态 */
    public static final String DICT_NORMAL = "0";

    /** 是否为系统默认（是） */
    public static final String YES = "Y";

    /** 是否菜单外链（是） */
    public static final String YES_FRAME = "0";

    /** 是否菜单外链（否） */
    public static final String NO_FRAME = "1";

    /** 菜单类型（目录） */
    public static final String TYPE_DIR = "M";

    /** 菜单类型（菜单） */
    public static final String TYPE_MENU = "C";

    /** 菜单类型（按钮） */
    public static final String TYPE_BUTTON = "F";

    /** Layout组件标识 */
    public final static String LAYOUT = "Layout";
    
    /** ParentView组件标识 */
    public final static String PARENT_VIEW = "ParentView";

    /** InnerLink组件标识 */
    public final static String INNER_LINK = "InnerLink";

    /** 校验是否唯一的返回标识 */
    public final static boolean UNIQUE = true;
    public final static boolean NOT_UNIQUE = false;

    /**
     * 用户名长度限制
     */
    public static final int USERNAME_MIN_LENGTH = 2;
    // 医疗账号以邮箱作为 sys_user.user_name（#61）；50 与 sys_user.user_name varchar(50)、sys_user.email varchar(50) 及 @Size(max=50) 对齐。
    // 31-50 字符的合法邮箱可注册、可登录；超过 50 字符的邮箱在发码/注册时以 400 明确拒绝（#82 长邮箱注册）。
    public static final int USERNAME_MAX_LENGTH = 50;

    /**
     * 邮箱长度限制（= sys_user.email 列宽）。
     * 医疗账号以邮箱作为登录名，邮箱上限同时决定 user_name 上限；分开命名是为了让「用户名上限」
     * 不被误读成邮箱契约，改动其一时必须同时核对另一个（#82 评审）。
     */
    public static final int EMAIL_MAX_LENGTH = 50;

    /**
     * 密码长度限制
     */
    public static final int PASSWORD_MIN_LENGTH = 5;
    // 医疗注册允许 8-32 位密码；登录前置校验不能比注册契约更严（#89 live smoke 发现）。
    public static final int PASSWORD_MAX_LENGTH = 32;
}
