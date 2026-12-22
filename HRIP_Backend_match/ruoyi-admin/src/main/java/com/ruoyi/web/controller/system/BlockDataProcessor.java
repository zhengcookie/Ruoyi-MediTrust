package com.ruoyi.web.controller.system;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

/**
 * 区块信息的旧入口占位。
 *
 * <p>链上客户端不再以 Spring bean 形式注入（节点离线时 bcosSDK 建连失败会让容器创建 bean 失败），
 * 真正的区块查询走 {@code BlockServiceImpl#getBlockchainInfo()}，由证据网关按需建连。
 */
@Controller
@RequestMapping("/block")
public class BlockDataProcessor {

    /**
     * 最新高度和最新交易Hash
     * @return
     */
//    @GetMapping("/blockchainInfo")
//    public String getBlockchainInfo() {
//        JSONObject requestObject = new JSONObject();
//	         <!--+++++++++++++++++++++++++++++++++++++++++++++++++-->
//			 <!--子任务3-2-1：获取区块链交易信息-->
//			 <!--+++++++++++++++++++++++++++++++++++++++++++++++++-->
//        return requestObject;
//
//    }
}
