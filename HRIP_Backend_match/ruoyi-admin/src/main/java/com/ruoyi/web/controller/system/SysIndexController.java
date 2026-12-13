package com.ruoyi.web.controller.system;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.ruoyi.common.config.RuoyiConfig;
import com.ruoyi.common.utils.StringUtils;

/**
 * 首页
 *
 * @author ruoyi
 */
@RestController
public class SysIndexController
{
    /** 系统基础配置 */
    @Autowired
    private RuoyiConfig ruoyiConfig;

    /**
     * 访问首页，提示语
     */
    @RequestMapping("/")
    public String index()
    {
        return StringUtils.format("欢迎使用{}后台管理框架，当前版本：v{}，请通过前端地址访问。", ruoyiConfig.getName(), ruoyiConfig.getVersion());
    }
    // 说明（issue #61 后续清理）：
    // 这里原本还有 /getInfo 与 /getConfig 两个返回硬编码占位 JSON 的方法，它们与
    // BlockController 的 /getInfo（医疗身份详情，produces=application/json）同路径。
    // 当请求不带 Accept: application/json 时，Spring 会优先匹配到占位方法，
    // 导致已登录客户端拿不到医疗身份数据（返回 {"name":"RuoYi","version":"3.8.0"}）。
    // 医疗 /getInfo 是唯一真实来源，占位方法已删除；/getConfig 无任何调用方且其
    // captchaEnabled=false 与真实配置相反，一并删除，避免误导。


}
