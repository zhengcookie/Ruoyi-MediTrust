package com.ruoyi.system.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.core.domain.entity.SysUser;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.SecurityUtils;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.system.contract.MedicalPlatform;
import com.ruoyi.system.domain.Appointments;
import com.ruoyi.system.domain.Info;
import com.ruoyi.system.domain.MedicalRecord;
import com.ruoyi.system.domain.MedicalUserProfile;
import com.ruoyi.system.mapper.AppointmentsMapper;
import com.ruoyi.system.mapper.InfoMapper;
import com.ruoyi.system.mapper.MedicalRecordMapper;
import com.ruoyi.system.mapper.MedicalUserProfileMapper;
import com.ruoyi.system.mapper.SysUserMapper;
import com.ruoyi.system.service.IBlockService;
import com.ruoyi.system.service.IMedicalIdentityService;
import com.ruoyi.system.service.MedicalAccessPolicy;
import com.ruoyi.system.service.MedicalAuditService;
import com.ruoyi.system.service.VerificationCodeService;

import org.fisco.bcos.sdk.abi.datatypes.generated.tuples.generated.*;
import org.fisco.bcos.sdk.client.Client;
import org.fisco.bcos.sdk.client.protocol.response.BcosBlock;
import org.fisco.bcos.sdk.client.protocol.response.TotalTransactionCount;
import org.fisco.bcos.sdk.crypto.keypair.CryptoKeyPair;
import org.fisco.bcos.sdk.model.TransactionReceipt;
import org.fisco.bcos.sdk.transaction.model.exception.ContractException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.math.BigInteger;
import java.util.*;

/**
 * 医疗业务服务实现。
 *
 * <p>T1 的两个根本性改动：
 * <ol>
 *   <li><b>身份只从 token 来</b>：任何方法都不再相信调用方传入的 userId；
 *       当前身份由 {@link IMedicalIdentityService#currentProfile()} 解析，
 *       归属判定集中在 {@link MedicalAccessPolicy}。</li>
 *   <li><b>数据库是业务事实来源</b>：登录凭据、预约、病历的读写都先落到 MySQL；
 *       链上调用退化为「尽力而为」的存证动作（T3 会替换为正式的 Evidence 网关），
 *       链不可用不再让用户完全无法登录/查看自己的数据。</li>
 * </ol>
 */
@Service
public class BlockServiceImpl implements IBlockService {

    private static final Logger log = LoggerFactory.getLogger(BlockServiceImpl.class);

    private static final int CODE_OK = 200;
    private static final int USER_TYPE_PATIENT = 1;
    private static final int USER_TYPE_DOCTOR = 2;
    private static final int USER_TYPE_ADMIN = 3;
    private static final int CODE_BAD_REQUEST = 400;
    private static final int CODE_UNAUTHORIZED = 401;
    private static final int CODE_FORBIDDEN = 403;
    private static final int CODE_NOT_FOUND = 404;

    @Resource
    private AppointmentsMapper appointmentsMapper;
    @Resource
    private InfoMapper infoMapper;
    @Resource
    private MedicalRecordMapper medicalRecordMapper;
    @Resource
    private MedicalUserProfileMapper profileMapper;
    @Resource
    private SysUserMapper sysUserMapper;
    @Resource
    private IMedicalIdentityService identityService;
    @Resource
    private VerificationCodeService verificationCodeService;
    @Resource
    private MedicalAuditService auditService;

    @Autowired
    private Client client;
    @Autowired
    private CryptoKeyPair cryptoKeyPair;
    @Value("${fisco.contractAddress.asset}")
    private String contractAddress;

    // ------------------------------------------------------------------
    // 注册 / 登录 / 验证码 / 改密
    // ------------------------------------------------------------------

    @Override
    public JSONObject register(Info info, String code) {
        JSONObject outPut = new JSONObject();
        // 自注册只允许患者/医生：管理员角色不能通过公开接口获得，否则任何人可自封超管
        if (info != null && info.getUserType() != null
                && info.getUserType().intValue() == USER_TYPE_ADMIN) {
            auditService.accessDenied("anonymous", "register-admin", "拒绝自注册管理员");
            outPut.put("code", CODE_FORBIDDEN);
            outPut.put("msg", "不允许注册管理员账号");
            return outPut;
        }
        if (info == null || info.getUserType() == null
                || (info.getUserType().intValue() != USER_TYPE_PATIENT
                    && info.getUserType().intValue() != USER_TYPE_DOCTOR)) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "用户类型不合法");
            return outPut;
        }
        if (!isAcceptablePassword(info.getPassword())) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "密码需为 8-32 位且同时包含字母和数字");
            return outPut;
        }
        if (StringUtils.isBlank(info.getEmail())) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "邮箱不能为空");
            return outPut;
        }
        // 注册同样必须服务端校验验证码：前端本地比对等于没有校验
        if (!verificationCodeService.verify(info.getEmail(), code)) {
            auditService.accessDenied("anonymous", "register", "验证码校验失败");
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "验证码错误或已过期");
            return outPut;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            // Convert UserType from String to BigInteger
            TransactionReceipt receipt = medicalPlatform.register(
                    info.getName(),
                    info.getGender(),
                    info.getAge(),
                    info.getUserType(),
                    info.getEmail());
            if (receipt == null || !receipt.isStatusOK()) {
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "用户创建失败! 链上存证未成功");
                return outPut;
            }
            // ID 必须与链上同源：login 用链上 userId 作为 info 表主键查库，
            // 若这里让 MySQL AUTO_INCREMENT 自己发号，两侧序号必然错位。
            BigInteger chainUserId = resolveChainUserId(medicalPlatform, receipt, info.getName());
            if (chainUserId == null) {
                outPut.put("code", CODE_BAD_REQUEST);
                outPut.put("msg", "用户创建失败! 无法获取链上用户ID");
                return outPut;
            }
            info.setId(chainUserId.longValue());
            // 落库前加密：此前明文存储，是独立的安全缺陷
            if (StringUtils.isNotBlank(info.getPassword())) {
                info.setPassword(SecurityUtils.encryptPassword(info.getPassword()));
            }
            infoMapper.insertInfo(info);
            // 绑定认证主体：失败不阻断注册，首次登录会再次幂等绑定
            try {
                identityService.bindAccount(info);
            } catch (Exception bindEx) {
                log.warn("注册后绑定医疗身份失败，将在首次登录时重试: {}", bindEx.getMessage());
            }
            outPut.put("code", CODE_OK);
            outPut.put("msg", "用户创建成功!");
            return outPut;
        } catch (Exception e) {
            log.error("用户注册失败", e);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "用户创建失败!");
            return outPut;
        }
    }

    /**
     * 解析链上为本次注册分配的 userId。
     * 优先取合约 register 返回的交易回执中的 UserRegistered 事件（userId 为 indexed 参数），
     * 事件缺失时退回按用户名查询链上 getUserId。
     */
    private BigInteger resolveChainUserId(MedicalPlatform medicalPlatform, TransactionReceipt receipt, String userName) {
        try {
            List<MedicalPlatform.UserRegisteredEventResponse> events =
                    medicalPlatform.getUserRegisteredEvents(receipt);
            if (events != null && !events.isEmpty() && events.get(0).userId != null) {
                return events.get(0).userId;
            }
        } catch (Exception e) {
            // 事件解析失败不致命，下面退回按用户名查询
            log.warn("解析 UserRegistered 事件失败，退回按用户名查询链上 ID", e);
        }
        try {
            BigInteger id = medicalPlatform.getUserId(userName);
            // 合约里查不到的账号返回 0
            return (id == null || BigInteger.ZERO.equals(id)) ? null : id;
        } catch (Exception e) {
            log.warn("按用户名查询链上 ID 失败", e);
            return null;
        }
    }

    /** 密码强度：长度 8-32，且字母与数字都要有（不引入额外依赖，规则集中在此一处） */
    private boolean isAcceptablePassword(String password) {
        if (StringUtils.isBlank(password) || password.length() < 8 || password.length() > 32) {
            return false;
        }
        boolean hasLetter = false;
        boolean hasDigit = false;
        for (char c : password.toCharArray()) {
            if (Character.isLetter(c)) {
                hasLetter = true;
            } else if (Character.isDigit(c)) {
                hasDigit = true;
            }
        }
        return hasLetter && hasDigit;
    }

    /**
     * 校验密码，并在命中存量明文时自动升级为 BCrypt。
     *
     * <p>迁移策略：历史数据是明文，直接改成只认 BCrypt 会把所有存量用户锁在门外。
     * 因此这里「BCrypt 优先，明文兜底」，明文校验成功后立刻回写哈希——
     * 用户无需任何操作，下一次登录起就走哈希比对。
     *
     * @return 校验是否通过
     */
    private boolean verifyAndUpgradePassword(Info info, String rawPassword) {
        String stored = info.getPassword();
        if (StringUtils.isBlank(stored)) {
            return false;
        }
        // BCrypt 哈希以 $2a$/$2b$/$2y$ 开头且长度为 60
        boolean looksHashed = stored.startsWith("$2a$") || stored.startsWith("$2b$") || stored.startsWith("$2y$");
        if (looksHashed) {
            return SecurityUtils.matchesPassword(rawPassword, stored);
        }
        // 存量明文：比对通过后升级
        if (stored.equals(rawPassword)) {
            try {
                info.setPassword(SecurityUtils.encryptPassword(rawPassword));
                infoMapper.updateInfo(info);
                auditService.passwordUpgraded(info.getName());
                log.warn("存量明文密码已升级为 BCrypt: infoId={}", info.getId());
            } catch (Exception e) {
                // 升级失败不影响本次登录
                log.warn("明文密码升级为 BCrypt 失败: userId={}", info.getId(), e);
            }
            return true;
        }
        return false;
    }

    @Override
    public JSONObject login(String userName, BigInteger userType, String password) {
        JSONObject outPut = new JSONObject();
        if (StringUtils.isBlank(userName) || StringUtils.isBlank(password)) {
            outPut.put("code", CODE_UNAUTHORIZED);
            outPut.put("msg", "用户名或密码错误");
            return outPut;
        }
        // 以数据库为准校验凭据，链不可用不影响登录
        Info dbAccount = findAccountByName(userName, userType);
        if (dbAccount != null) {
            if (!verifyAndUpgradePassword(dbAccount, password)) {
                auditService.login(userName, roleOf(dbAccount), false);
                outPut.put("code", CODE_UNAUTHORIZED);
                outPut.put("msg", "用户名或密码错误");
                return outPut;
            }
            auditService.login(userName, roleOf(dbAccount), true);
            return fillLoginResult(outPut, dbAccount);
        }
        // 历史兼容：库内没有该用户名时，退回「链上 ID → info 主键」的旧定位方式
        return loginViaChainFallback(userName, userType, password, outPut);
    }

    private JSONObject loginViaChainFallback(String userName, BigInteger userType, String password, JSONObject outPut) {
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            BigInteger userId = medicalPlatform.getUserId(userName);
            if (userId == null || BigInteger.ZERO.equals(userId)) {
                outPut.put("code", CODE_UNAUTHORIZED);
                outPut.put("msg", "用户名或密码错误");
                return outPut;
            }
            Tuple7<BigInteger, String, String, BigInteger, BigInteger, String, String> accountInfo =
                    medicalPlatform.users(userId);
            Info info = infoMapper.selectInfoById(userId.longValue());
            if (info == null) {
                outPut.put("code", CODE_UNAUTHORIZED);
                outPut.put("msg", "用户名或密码错误");
                return outPut;
            }
            boolean passwordOk = verifyAndUpgradePassword(info, password);
            if (info.getName().equals(userName) && passwordOk && userType != null
                    && userType.equals(accountInfo.getValue5())) {
                outPut.put("code", CODE_OK);
                outPut.put("msg", "用户登录成功");
                outPut.put("id", accountInfo.getValue1());
                outPut.put("name", accountInfo.getValue2());
                outPut.put("gender", accountInfo.getValue3());
                outPut.put("age", accountInfo.getValue4());
                outPut.put("userType", accountInfo.getValue5());
                outPut.put("address", accountInfo.getValue6());
                outPut.put("email", accountInfo.getValue7());
                outPut.put("avatar", info.getAvatar());
                auditService.login(userName, roleOf(info), true);
                return outPut;
            }
            auditService.login(userName, roleOf(info), false);
            outPut.put("code", CODE_UNAUTHORIZED);
            outPut.put("msg", "用户名或密码错误");
            return outPut;
        } catch (Exception e) {
            // 链不可用时也绝不能把 500 抛给登录页
            log.warn("链上回退登录失败: userName={}", userName, e);
            outPut.put("code", CODE_UNAUTHORIZED);
            outPut.put("msg", "用户名或密码错误");
            return outPut;
        }
    }

    private JSONObject fillLoginResult(JSONObject outPut, Info account) {
        outPut.put("code", CODE_OK);
        outPut.put("msg", "用户登录成功");
        outPut.put("id", account.getId());
        outPut.put("name", account.getName());
        outPut.put("gender", account.getGender());
        outPut.put("age", account.getAge());
        outPut.put("userType", account.getUserType());
        outPut.put("email", account.getEmail());
        outPut.put("avatar", account.getAvatar());
        MedicalUserProfile profile = profileMapper.selectByInfoId(account.getId());
        outPut.put("address", profile != null && profile.getChainAddress() != null ? profile.getChainAddress() : "");
        return outPut;
    }

    /** 按姓名（精确）+ 用户类型查医疗账号；查不到返回 null */
    private Info findAccountByName(String userName, BigInteger userType) {
        Info query = new Info();
        query.setName(userName);
        if (userType != null) {
            query.setUserType(userType);
        }
        List<Info> candidates = infoMapper.selectInfoList(query);
        if (candidates == null) {
            return null;
        }
        for (Info candidate : candidates) {
            if (userName.equals(candidate.getName())
                    && (userType == null || userType.equals(candidate.getUserType()))) {
                return candidate;
            }
        }
        return null;
    }

    private String roleOf(Info account) {
        if (account == null || account.getUserType() == null) {
            return MedicalAccessPolicy.ROLE_PATIENT;
        }
        int type = account.getUserType().intValue();
        if (type == 2) {
            return MedicalAccessPolicy.ROLE_DOCTOR;
        }
        if (type == 3) {
            return MedicalAccessPolicy.ROLE_ADMIN;
        }
        return MedicalAccessPolicy.ROLE_PATIENT;
    }

    @Override
    public JSONObject sendCode(String email) {
        JSONObject outPut = new JSONObject();
        if (StringUtils.isBlank(email)) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "邮箱不能为空");
            return outPut;
        }
        try {
            String code = verificationCodeService.issue(email);
            outPut.put("code", CODE_OK);
            outPut.put("msg", "验证码已发送至 " + VerificationCodeService.maskEmail(email));
            // CODE-01：默认不把验证码写回响应；仅本地/演示环境显式开启时才回传
            if (verificationCodeService.isExposeEnabled()) {
                outPut.put("verificationCode", code);
            }
            return outPut;
        } catch (ServiceException se) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", se.getMessage());
            return outPut;
        } catch (Exception e) {
            log.error("发送验证码失败: email={}", VerificationCodeService.maskEmail(email), e);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "验证码发送失败，请稍后再试");
            return outPut;
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public JSONObject forgetPassword(String userName, BigInteger userType, String code, String password) {
        JSONObject outPut = new JSONObject();
        if (StringUtils.isBlank(userName) || StringUtils.isBlank(code) || StringUtils.isBlank(password)) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "用户名、验证码与新密码均不能为空");
            return outPut;
        }
        Info account = findAccountByName(userName, userType);
        // 统一失败文案，避免通过返回差异枚举账号
        if (account == null || StringUtils.isBlank(account.getEmail())
                || !verificationCodeService.verify(account.getEmail(), code)) {
            auditService.passwordReset(userName, false);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "验证码错误或已过期");
            return outPut;
        }
        String hashed = SecurityUtils.encryptPassword(password);
        Info update = new Info();
        update.setId(account.getId());
        update.setPassword(hashed);
        infoMapper.updateInfo(update);
        // 认证主体（sys_user）同步密码，避免两处凭据漂移
        MedicalUserProfile profile = profileMapper.selectByInfoId(account.getId());
        if (profile != null) {
            SysUser sysUser = new SysUser();
            sysUser.setUserId(profile.getSysUserId());
            sysUser.setPassword(hashed);
            sysUser.setUpdateBy("system");
            sysUser.setUpdateTime(new Date());
            sysUserMapper.updateUser(sysUser);
        }
        auditService.passwordReset(userName, true);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "密码重置成功");
        return outPut;
    }

    // ------------------------------------------------------------------
    // 档案
    // ------------------------------------------------------------------

    @Override
    public JSONObject getInfo() {
        JSONObject outPut = new JSONObject();
        MedicalUserProfile profile = identityService.currentProfile();
        Info info = infoMapper.selectInfoById(profile.getInfoId());
        if (info == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "获取数据失败! 用户信息不存在");
            return outPut;
        }
        outPut.put("id", info.getId());
        outPut.put("name", info.getName());
        outPut.put("gender", info.getGender());
        outPut.put("age", info.getAge());
        outPut.put("userType", info.getUserType());
        outPut.put("email", info.getEmail());
        outPut.put("avatar", info.getAvatar());
        outPut.put("address", profile.getChainAddress() == null ? "" : profile.getChainAddress());
        outPut.put("medicalRole", profile.getMedicalRole());
        outPut.put("code", CODE_OK);
        outPut.put("msg", "获取数据成功!");
        return outPut;
    }

    @Override
    public JSONObject updateInfo(Info info) {
        JSONObject outPut = new JSONObject();
        MedicalUserProfile profile = identityService.currentProfile();
        Info current = infoMapper.selectInfoById(profile.getInfoId());
        if (current == null) {
            outPut.put("code", CODE_NOT_FOUND);
            outPut.put("msg", "用户信息不存在");
            return outPut;
        }
        if (info == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "用户信息更新失败!");
            return outPut;
        }
        // 白名单：只允许改展示类字段；id / name / password / userType 一律忽略，
        // 防止通过改姓名绕过基于姓名的归属校验，或直接改角色提权。
        Info update = new Info();
        update.setId(current.getId());
        update.setGender(StringUtils.isNotBlank(info.getGender()) ? info.getGender() : null);
        update.setAge(info.getAge() != null ? info.getAge() : null);
        update.setEmail(StringUtils.isNotBlank(info.getEmail()) ? info.getEmail() : null);
        update.setAvatar(StringUtils.isNotBlank(info.getAvatar()) ? info.getAvatar() : null);
        infoMapper.updateInfo(update);

        // 档案快照与链上信息尽力同步（链不可用不阻断资料修改）
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.updateUser(BigInteger.valueOf(current.getId()), current.getName(),
                    update.getGender() != null ? update.getGender() : current.getGender(),
                    update.getAge() != null ? update.getAge() : current.getAge(),
                    update.getEmail() != null ? update.getEmail() : current.getEmail());
        } catch (Exception e) {
            log.warn("链上用户资料同步失败（本地已更新）: infoId={}", current.getId(), e);
        }
        outPut.put("code", CODE_OK);
        outPut.put("msg", "用户信息更新成功!");
        return outPut;
    }

    // ------------------------------------------------------------------
    // 名单
    // ------------------------------------------------------------------

    @Override
    public List<JSONObject> getAllDoctorsName() {
        return listAccountsByUserType(BigInteger.valueOf(2), true);
    }

    @Override
    public List<JSONObject> getAllPatientsName() {
        return listAccountsByUserType(BigInteger.ONE, false);
    }

    private List<JSONObject> listAccountsByUserType(BigInteger userType, boolean doctorShape) {
        List<JSONObject> result = new ArrayList<>();
        Info query = new Info();
        query.setUserType(userType);
        List<Info> accounts = infoMapper.selectInfoList(query);
        if (accounts == null) {
            return result;
        }
        for (Info account : accounts) {
            JSONObject item = new JSONObject();
            if (doctorShape) {
                item.put("doctorId", account.getId());
                item.put("doctorName", account.getName());
            } else {
                item.put("patientId", account.getId());
                item.put("patientName", account.getName());
            }
            result.add(item);
        }
        return result;
    }

    @Override
    public List<JSONObject> getPatientsList() {
        List<JSONObject> result = new ArrayList<>();
        MedicalUserProfile profile = identityService.currentProfile();
        String role = profile.getMedicalRole();
        // 患者只能看到自己；管理员默认不可浏览患者名单（最小权限，禁止全量导出）
        if (MedicalAccessPolicy.ROLE_PATIENT.equals(role)) {
            Info self = infoMapper.selectInfoById(profile.getInfoId());
            if (self != null) {
                result.add(patientItem(self));
            }
            return result;
        }
        if (!MedicalAccessPolicy.ROLE_DOCTOR.equals(role)) {
            auditService.accessDenied(role, profile.getRealName(), "患者名单（管理员默认不可读）");
            return result;
        }
        // 医生只看自己的责任患者：按精确姓名从预约表取，不能按 LIKE 或全量
        List<String> names = appointmentsMapper.selectPatientNamesByDoctor(profile.getRealName());
        if (names == null || names.isEmpty()) {
            return result;
        }
        List<Info> accounts = infoMapper.selectInfoByNames(names);
        if (accounts == null) {
            return result;
        }
        auditService.sensitiveView(role, profile.getRealName(), "患者名单");
        for (Info account : accounts) {
            result.add(patientItem(account));
        }
        return result;
    }

    private JSONObject patientItem(Info account) {
        JSONObject item = new JSONObject();
        item.put("userId", account.getId());
        item.put("name", account.getName());
        item.put("gender", account.getGender());
        item.put("age", account.getAge());
        item.put("email", account.getEmail());
        return item;
    }

    // ------------------------------------------------------------------
    // 预约
    // ------------------------------------------------------------------

    @Override
    public JSONObject createAppointment(Appointments appointment) {
        JSONObject outPut = new JSONObject();
        MedicalUserProfile profile = identityService.currentProfile();
        String role = profile.getMedicalRole();
        if (appointment == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "挂号预约失败");
            return outPut;
        }
        if (MedicalAccessPolicy.ROLE_PATIENT.equals(role)) {
            // 患者只能给自己挂号，忽略请求里的 patientName
            appointment.setPatientName(profile.getRealName());
        } else if (MedicalAccessPolicy.ROLE_DOCTOR.equals(role)) {
            appointment.setDoctorName(profile.getRealName());
        } else {
            outPut.put("code", CODE_FORBIDDEN);
            outPut.put("msg", "管理员不参与挂号");
            return outPut;
        }
        if (StringUtils.isBlank(appointment.getPatientName()) || StringUtils.isBlank(appointment.getDoctorName())) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "挂号预约失败：患者与医生不能为空");
            return outPut;
        }
        // 链上存证尽力而为；本地库是业务事实来源
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            BigInteger createdAt = BigInteger.valueOf(
                    appointment.getCreatedAt() == null ? System.currentTimeMillis() : appointment.getCreatedAt().getTime());
            TransactionReceipt receipt = medicalPlatform.createAppointment(
                    appointment.getPatientName(), appointment.getDoctorName(),
                    appointment.getHospitalName(), appointment.getDepartment(),
                    appointment.getRemark(), createdAt);
            if (receipt == null || !receipt.isStatusOK()) {
                log.warn("预约链上存证未成功，已写入本地库: patient={}", appointment.getPatientName());
            }
        } catch (Exception e) {
            log.warn("预约链上存证失败（本地已写入）: {}", e.getMessage());
        }
        appointmentsMapper.insertAppointment(appointment);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "挂号预约成功，请前往挂号预约的科室就诊");
        return outPut;
    }

    @Override
    public JSONObject updateAppointment(Appointments appointment) {
        JSONObject outPut = new JSONObject();
        if (appointment == null || appointment.getId() == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "更新失败：缺少预约 ID");
            return outPut;
        }
        Appointments existing = appointmentsMapper.selectAppointmentById(appointment.getId());
        JSONObject denied = requireAppointmentAccess(existing, "更新预约");
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.updateAppointment(BigInteger.valueOf(appointment.getId()),
                    appointment.getHospitalName(), appointment.getDepartment(), appointment.getRemark(),
                    BigInteger.valueOf(System.currentTimeMillis()));
        } catch (Exception e) {
            log.warn("预约更新链上存证失败（本地已更新）: id={}", appointment.getId(), e);
        }
        Appointments update = new Appointments();
        update.setId(appointment.getId());
        update.setHospitalName(appointment.getHospitalName());
        update.setDepartment(appointment.getDepartment());
        update.setRemark(appointment.getRemark());
        appointmentsMapper.updateAppointment(update);
        outPut.put("code", CODE_OK);
        outPut.put("msg", "更新成功");
        return outPut;
    }

    @Override
    public JSONObject completeAppointment(BigInteger appointmentId) {
        JSONObject outPut = new JSONObject();
        Appointments existing = appointmentsMapper.selectAppointmentById(appointmentId.longValue());
        JSONObject denied = requireAppointmentAccess(existing, "完成预约");
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.completeAppointment(appointmentId);
            outPut.put("code", CODE_OK);
            outPut.put("msg", "完成挂号预约成功");
        } catch (Exception e) {
            log.warn("完成预约链上调用失败: id={}", appointmentId, e);
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "链上服务不可用，无法完成预约，请稍后重试");
        }
        return outPut;
    }

    @Override
    public JSONObject deleteAppointment(BigInteger appointmentId) {
        JSONObject outPut = new JSONObject();
        Appointments existing = appointmentsMapper.selectAppointmentById(appointmentId.longValue());
        JSONObject denied = requireAppointmentAccess(existing, "删除预约");
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.deleteAppointment(appointmentId);
        } catch (Exception e) {
            log.warn("删除预约链上存证失败（本地已删除）: id={}", appointmentId, e);
        }
        appointmentsMapper.deleteAppointmentById(appointmentId.longValue());
        outPut.put("code", CODE_OK);
        outPut.put("msg", "删除挂号预约成功");
        return outPut;
    }

    @Override
    public JSONObject getSickAppointment(BigInteger appointmentId) {
        Appointments existing = appointmentsMapper.selectAppointmentById(appointmentId.longValue());
        JSONObject denied = requireAppointmentAccess(existing, "查看预约");
        if (denied != null) {
            return denied;
        }
        return appointmentToJson(existing);
    }

    @Override
    public List<Object> getAppointmentsList() {
        MedicalUserProfile profile = identityService.currentProfile();
        String role = profile.getMedicalRole();
        List<Appointments> rows;
        if (MedicalAccessPolicy.ROLE_PATIENT.equals(role)) {
            rows = appointmentsMapper.selectAppointmentsByPatientExact(profile.getRealName());
        } else if (MedicalAccessPolicy.ROLE_DOCTOR.equals(role)) {
            rows = appointmentsMapper.selectAppointmentsByDoctorExact(profile.getRealName());
        } else {
            // 管理员默认不读就诊正文（Q4 最小权限），只提供统计与元数据
            rows = Collections.emptyList();
        }
        List<Object> outPut = new ArrayList<>();
        if (rows != null) {
            for (Appointments row : rows) {
                outPut.add(appointmentToJson(row));
            }
        }
        return outPut;
    }

    /** 归属校验：查不到 404，越权 403 */
    private JSONObject requireAppointmentAccess(Appointments existing, String action) {
        if (existing == null) {
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_NOT_FOUND);
            denied.put("msg", action + "失败：预约不存在");
            return denied;
        }
        MedicalUserProfile profile = identityService.currentProfile();
        boolean allowed;
        if ("查看预约".equals(action)) {
            allowed = MedicalAccessPolicy.canViewAppointment(profile.getMedicalRole(), profile.getRealName(),
                    existing.getPatientName(), existing.getDoctorName());
        } else {
            allowed = MedicalAccessPolicy.canManageAppointment(profile.getMedicalRole(), profile.getRealName(),
                    existing.getPatientName(), existing.getDoctorName());
        }
        if (!allowed) {
            auditService.accessDenied(profile.getMedicalRole(), profile.getRealName(), "appointment:" + existing.getId());
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_FORBIDDEN);
            denied.put("msg", "无权操作该预约");
            return denied;
        }
        return null;
    }

    private JSONObject appointmentToJson(Appointments row) {
        JSONObject json = new JSONObject();
        json.put("code", CODE_OK);
        json.put("appointmentId", row.getId());
        json.put("patientName", row.getPatientName());
        json.put("doctorName", row.getDoctorName());
        json.put("hospitalName", row.getHospitalName());
        json.put("department", row.getDepartment());
        json.put("remark", row.getRemark());
        json.put("createTime", row.getCreatedAt() == null ? null : row.getCreatedAt().getTime());
        // 完成状态当前只存在于链上；T2 会落到本地状态字段，这里先给缺省值
        json.put("isCompleted", Boolean.FALSE);
        return json;
    }

    // ------------------------------------------------------------------
    // 病历
    // ------------------------------------------------------------------

    @Override
    public JSONObject createMedicalRecord(MedicalRecord medicalRecord) {
        JSONObject outPut = new JSONObject();
        MedicalUserProfile profile = identityService.currentProfile();
        if (medicalRecord == null || StringUtils.isBlank(medicalRecord.getPatientName())) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "病历添加失败：患者不能为空");
            return outPut;
        }
        if (!MedicalAccessPolicy.canCreateMedicalRecord(profile.getMedicalRole(), profile.getRealName(),
                medicalRecord.getDoctorName())) {
            // 医生只能以自己的身份开病历；管理员/患者不得写病历正文
            if (MedicalAccessPolicy.ROLE_DOCTOR.equals(profile.getMedicalRole())) {
                medicalRecord.setDoctorName(profile.getRealName());
            } else {
                auditService.accessDenied(profile.getMedicalRole(), profile.getRealName(), "record:create");
                outPut.put("code", CODE_FORBIDDEN);
                outPut.put("msg", "只有医生可以书写病历");
                return outPut;
            }
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            BigInteger createdAt = BigInteger.valueOf(
                    medicalRecord.getCreatedAt() == null ? System.currentTimeMillis() : medicalRecord.getCreatedAt().getTime());
            TransactionReceipt receipt = medicalPlatform.createMedicalRecord(
                    medicalRecord.getPatientName(), medicalRecord.getDoctorName(),
                    medicalRecord.getHospitalName(), medicalRecord.getDepartment(),
                    medicalRecord.getRegistrationInfo(), medicalRecord.getPastMedicalHistory(),
                    medicalRecord.getCurrentMedicalHistory(), createdAt);
            if (receipt == null || !receipt.isStatusOK()) {
                log.warn("病历链上存证未成功，已写入本地库: patient={}", medicalRecord.getPatientName());
            }
        } catch (Exception e) {
            log.warn("病历链上存证失败（本地已写入）: {}", e.getMessage());
        }
        medicalRecordMapper.insertMedicalRecord(medicalRecord);
        outPut.put("msg", "病历添加成功");
        outPut.put("code", CODE_OK);
        return outPut;
    }

    @Override
    public JSONObject updateMedicalRecord(MedicalRecord medicalRecord) {
        JSONObject outPut = new JSONObject();
        if (medicalRecord == null || medicalRecord.getId() == null) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "病历信息更新失败：缺少病历 ID");
            return outPut;
        }
        MedicalRecord existing = medicalRecordMapper.selectMedicalRecordById(medicalRecord.getId().intValue());
        JSONObject denied = requireMedicalRecordWrite(existing);
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.updateMedicalRecord(BigInteger.valueOf(medicalRecord.getId()),
                    medicalRecord.getHospitalName(), medicalRecord.getDepartment(),
                    medicalRecord.getRegistrationInfo(), medicalRecord.getPastMedicalHistory(),
                    medicalRecord.getCurrentMedicalHistory(),
                    BigInteger.valueOf(System.currentTimeMillis()));
        } catch (Exception e) {
            log.warn("病历更新链上存证失败（本地已更新）: id={}", medicalRecord.getId(), e);
        }
        MedicalRecord update = new MedicalRecord();
        update.setId(medicalRecord.getId());
        update.setHospitalName(medicalRecord.getHospitalName());
        update.setDepartment(medicalRecord.getDepartment());
        update.setRegistrationInfo(medicalRecord.getRegistrationInfo());
        update.setPastMedicalHistory(medicalRecord.getPastMedicalHistory());
        update.setCurrentMedicalHistory(medicalRecord.getCurrentMedicalHistory());
        medicalRecordMapper.updateMedicalRecord(update);
        outPut.put("msg", "病历信息更新成功");
        outPut.put("code", CODE_OK);
        return outPut;
    }

    @Override
    public JSONObject completeMedicalRecord(BigInteger recordId) {
        JSONObject outPut = new JSONObject();
        MedicalRecord existing = medicalRecordMapper.selectMedicalRecordById(recordId.intValue());
        JSONObject denied = requireMedicalRecordWrite(existing);
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.completeMedicalRecord(recordId);
            outPut.put("msg", "病历信息已完成");
            outPut.put("code", CODE_OK);
        } catch (Exception e) {
            log.warn("完成病历链上调用失败: id={}", recordId, e);
            outPut.put("msg", "链上服务不可用，无法完成病历，请稍后重试");
            outPut.put("code", CODE_BAD_REQUEST);
        }
        return outPut;
    }

    @Override
    public JSONObject deleteMedicalRecord(BigInteger recordId) {
        JSONObject outPut = new JSONObject();
        MedicalRecord existing = medicalRecordMapper.selectMedicalRecordById(recordId.intValue());
        JSONObject denied = requireMedicalRecordWrite(existing);
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            medicalPlatform.deleteMedicalRecord(recordId);
        } catch (Exception e) {
            log.warn("删除病历链上存证失败（本地已删除）: id={}", recordId, e);
        }
        medicalRecordMapper.deleteMedicalRecordById(recordId.intValue());
        outPut.put("msg", "病历信息删除成功");
        outPut.put("code", CODE_OK);
        return outPut;
    }

    @Override
    public List<JSONObject> getMedicalRecordList() {
        MedicalUserProfile profile = identityService.currentProfile();
        String role = profile.getMedicalRole();
        List<MedicalRecord> rows;
        if (MedicalAccessPolicy.ROLE_PATIENT.equals(role)) {
            rows = medicalRecordMapper.selectMedicalRecordByPatientName(profile.getRealName());
        } else if (MedicalAccessPolicy.ROLE_DOCTOR.equals(role)) {
            rows = medicalRecordMapper.selectMedicalRecordByDoctorName(profile.getRealName());
        } else {
            rows = Collections.emptyList();
        }
        List<JSONObject> outPut = new ArrayList<>();
        if (rows != null) {
            for (MedicalRecord row : rows) {
                outPut.add(medicalRecordToJson(row));
            }
        }
        return outPut;
    }

    @Override
    public JSONObject getMedicalRecordByIdentityNumber(BigInteger recordId) {
        MedicalRecord existing = medicalRecordMapper.selectMedicalRecordById(recordId.intValue());
        if (existing == null) {
            JSONObject notFound = new JSONObject();
            notFound.put("code", CODE_NOT_FOUND);
            notFound.put("msg", recordId + "病历不存在");
            return notFound;
        }
        MedicalUserProfile profile = identityService.currentProfile();
        if (!MedicalAccessPolicy.canViewMedicalRecord(profile.getMedicalRole(), profile.getRealName(),
                existing.getPatientName(), existing.getDoctorName())) {
            auditService.accessDenied(profile.getMedicalRole(), profile.getRealName(), "record:" + recordId);
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_FORBIDDEN);
            denied.put("msg", "无权查看该病历");
            return denied;
        }
        auditService.sensitiveView(profile.getMedicalRole(), profile.getRealName(), "record:" + recordId);
        return medicalRecordToJson(existing);
    }

    private JSONObject requireMedicalRecordWrite(MedicalRecord existing) {
        if (existing == null) {
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_NOT_FOUND);
            denied.put("msg", "病历不存在");
            return denied;
        }
        MedicalUserProfile profile = identityService.currentProfile();
        if (!MedicalAccessPolicy.canWriteMedicalRecord(profile.getMedicalRole(), profile.getRealName(),
                existing.getDoctorName())) {
            auditService.accessDenied(profile.getMedicalRole(), profile.getRealName(), "record:" + existing.getId());
            JSONObject denied = new JSONObject();
            denied.put("code", CODE_FORBIDDEN);
            denied.put("msg", "只有该病历的主治医生可以修改");
            return denied;
        }
        return null;
    }

    private JSONObject medicalRecordToJson(MedicalRecord row) {
        JSONObject json = new JSONObject();
        json.put("code", CODE_OK);
        json.put("recordId", row.getId());
        json.put("patientName", row.getPatientName());
        json.put("doctorName", row.getDoctorName());
        json.put("hospitalName", row.getHospitalName());
        json.put("department", row.getDepartment());
        json.put("registrationInfo", row.getRegistrationInfo());
        json.put("pastMedicalHistory", row.getPastMedicalHistory());
        json.put("currentMedicalHistory", row.getCurrentMedicalHistory());
        json.put("createTime", row.getCreatedAt() == null ? null : row.getCreatedAt().getTime());
        // 完成状态当前只存在于链上；T2 会落到本地状态字段
        json.put("isFilled", Boolean.FALSE);
        return json;
    }

    // ------------------------------------------------------------------
    // 统计 / 链元数据
    // ------------------------------------------------------------------

    @Override
    public Map<String, Object> getAll() {
        Map<String, Object> response = new HashMap<>();
        MedicalUserProfile profile = identityService.currentProfile();
        int appointments;
        int records;
        if (MedicalAccessPolicy.ROLE_PATIENT.equals(profile.getMedicalRole())) {
            appointments = sizeOf(appointmentsMapper.selectAppointmentsByPatientExact(profile.getRealName()));
            records = sizeOf(medicalRecordMapper.selectMedicalRecordByPatientName(profile.getRealName()));
        } else if (MedicalAccessPolicy.ROLE_DOCTOR.equals(profile.getMedicalRole())) {
            appointments = sizeOf(appointmentsMapper.selectAppointmentsByDoctorExact(profile.getRealName()));
            records = sizeOf(medicalRecordMapper.selectMedicalRecordByDoctorName(profile.getRealName()));
        } else {
            appointments = sizeOf(appointmentsMapper.selectAppointmentList(new Appointments()));
            records = sizeOf(medicalRecordMapper.selectMedicalRecordList(new MedicalRecord()));
        }
        response.put("appointment", appointments);
        response.put("medicalRecord", records);
        return response;
    }

    private int sizeOf(List<?> list) {
        return list == null ? 0 : list.size();
    }

    @Override
    public ResponseEntity<Map<String, Object>> getImage(String imagePath) {
        // 历史上的文件读取接口没有任何校验与实现，T1 直接下线，避免成为任意文件读取入口
        return ResponseEntity.notFound().build();
    }

    @Override
    public Map<String, Object> getBlockchainInfo() {
        Map<String, Object> response = new HashMap<>();
        try {
            BigInteger latestBlockNumber = client.getBlockNumber().getBlockNumber();
            BcosBlock block = client.getBlockByNumber(latestBlockNumber, true);
            List<BcosBlock.TransactionResult> transactions = block.getBlock().getTransactions();
            if (transactions != null && !transactions.isEmpty()) {
                BcosBlock.TransactionResult transactionResult = transactions.get(transactions.size() - 1);
                if (transactionResult instanceof BcosBlock.TransactionObject) {
                    // 仅用于日志排障，不回传给前端
                    log.debug("latest tx: {}", ((BcosBlock.TransactionObject) transactionResult).getHash());
                }
            }
            TotalTransactionCount totalTransactionCount = client.getTotalTransactionCount();
            String hexString = totalTransactionCount.getTotalTransactionCount().getTxSum();
            hexString = hexString.startsWith("0x") ? hexString.substring(2) : hexString;
            response.put("blockNumber", latestBlockNumber);
            response.put("transactionCount", Integer.parseInt(hexString, 16));
            response.put("available", true);
        } catch (Exception e) {
            log.warn("链上元数据不可用: {}", e.getMessage());
            response.put("blockNumber", 0);
            response.put("transactionCount", 0);
            response.put("available", false);
        }
        return response;
    }

    @Override
    public JSONObject isCompleteMedicalRecord(BigInteger recordId) {
        JSONObject outPut = new JSONObject();
        MedicalRecord existing = medicalRecordMapper.selectMedicalRecordById(recordId.intValue());
        JSONObject denied = requireMedicalRecordWrite(existing);
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            outPut.put("code", CODE_OK);
            outPut.put("data", medicalPlatform.iscompleteMedicalRecord(recordId));
        } catch (Exception e) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "链上服务不可用");
        }
        return outPut;
    }

    @Override
    public JSONObject isCompletedAppointment(BigInteger appointmentId) {
        JSONObject outPut = new JSONObject();
        Appointments existing = appointmentsMapper.selectAppointmentById(appointmentId.longValue());
        JSONObject denied = requireAppointmentAccess(existing, "查看预约");
        if (denied != null) {
            return denied;
        }
        try {
            MedicalPlatform medicalPlatform = MedicalPlatform.load(contractAddress, client, cryptoKeyPair);
            outPut.put("code", CODE_OK);
            outPut.put("data", medicalPlatform.isCompletedApoointment(appointmentId));
        } catch (Exception e) {
            outPut.put("code", CODE_BAD_REQUEST);
            outPut.put("msg", "链上服务不可用");
        }
        return outPut;
    }
}
