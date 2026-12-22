package com.rsdp.service.identity;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.rsdp.dto.request.UserCreateRequest;
import com.rsdp.dto.request.PasswordUpdateRequest;
import com.rsdp.dto.request.UserPreferenceUpdateRequest;
import com.rsdp.dto.request.UserProfileUpdateRequest;
import com.rsdp.dto.request.UserUpdateRequest;
import com.rsdp.dto.response.UserResponse;
import com.rsdp.entity.SysRole;
import com.rsdp.entity.SysUser;
import com.rsdp.entity.SysUserFactory;
import com.rsdp.entity.SysUserRole;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.SysRoleMapper;
import com.rsdp.security.SecurityOperatorContext;
import com.rsdp.security.SecurityUser;
import com.rsdp.mapper.SysUserFactoryMapper;
import com.rsdp.mapper.SysUserMapper;
import com.rsdp.mapper.SysUserRoleMapper;
import com.rsdp.util.IdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 用户管理服务。
 */
@Service
@RequiredArgsConstructor
public class UserService {

    private final SysUserMapper sysUserMapper;
    private final SysRoleMapper sysRoleMapper;
    private final SysUserRoleMapper sysUserRoleMapper;
    private final SysUserFactoryMapper sysUserFactoryMapper;
    private final PasswordEncoder passwordEncoder;
    private final UserRoleService userRoleService;
    private final UserFactoryService userFactoryService;
    private final PermissionService permissionService;
    private final InviteService inviteService;
    private final AuditLogService auditLogService;

    /**
     * 分页查询用户列表。
     *
     * @param page     页码
     * @param size     每页大小
     * @param keyword  关键词（用户名/昵称/企业/分组）
     * @return 用户分页结果
     */
    @Transactional(readOnly = true)
    public Page<UserResponse> listUsers(int page, int size, String keyword) {
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            wrapper.and(w -> w.like("username", keyword).or().like("nickname", keyword)
                .or().like("company_name", keyword).or().like("group_name", keyword));
        }
        wrapper.orderByDesc("created_at");
        Page<SysUser> userPage = sysUserMapper.selectPage(new Page<>(page, size), wrapper);

        List<String> userIds = userPage.getRecords().stream()
            .map(SysUser::getUserId)
            .collect(Collectors.toList());
        Map<String, SysRole> roleMap = batchGetRoleMap(userIds);
        Map<String, List<String>> factoryCodeMap = batchGetFactoryCodeMap(userIds);

        List<UserResponse> records = userPage.getRecords().stream()
            .map(user -> toListResponse(
                user,
                roleMap.get(user.getUserId()),
                factoryCodeMap.getOrDefault(user.getUserId(), Collections.emptyList())
            ))
            .collect(Collectors.toList());

        Page<UserResponse> result = new Page<>(userPage.getCurrent(), userPage.getSize(), userPage.getTotal());
        result.setRecords(records);
        return result;
    }

    /**
     * 创建用户。
     *
     * @param request 创建请求
     * @return 用户响应
     */
    @Transactional
    public UserResponse createUser(UserCreateRequest request) {
        if (sysUserMapper.selectByUsername(request.getUsername()) != null) {
            throw new BusinessException("用户名已存在");
        }

        SysRole role = sysRoleMapper.selectByRoleCode(request.getRoleCode());
        if (role == null) {
            throw new BusinessException("角色不存在: " + request.getRoleCode());
        }
        requireFactoryBinding(request.getRoleCode(), request.getFactoryCodes());

        SysUser user = new SysUser();
        user.setUserId(IdGenerator.userId());
        user.setUsername(request.getUsername());
        user.setPasswordHash(passwordEncoder.encode(request.getPassword()));
        user.setNickname(request.getNickname());
        user.setCompanyName(request.getCompanyName());
        user.setGroupName(request.getGroupName());
        user.setStatus("active");
        user.setViewFullCatalog(request.getViewFullCatalog() != null ? request.getViewFullCatalog() : false);
        user.setInviteCode(inviteService.generateUniqueInviteCode());
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.insert(user);

        userRoleService.assignRole(user.getUserId(), role.getRoleId());
        userFactoryService.resetFactories(user.getUserId(), request.getFactoryCodes());

        return toResponse(user);
    }

    /**
     * 编辑用户。
     *
     * @param userId  用户 ID
     * @param request 编辑请求
     * @return 用户响应
     */
    @Transactional
    public UserResponse updateUser(String userId, UserUpdateRequest request) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }

        SysRole role = sysRoleMapper.selectByRoleCode(request.getRoleCode());
        if (role == null) {
            throw new BusinessException("角色不存在: " + request.getRoleCode());
        }

        // 禁止修改当前登录用户自己的角色
        String currentUserId = getCurrentUserId();
        if (userId.equals(currentUserId)) {
            List<String> existingRoleCodes = userRoleService.getRoleCodesByUserId(userId);
            String existingRoleCode = existingRoleCodes.isEmpty() ? null : existingRoleCodes.get(0);
            if (!request.getRoleCode().equals(existingRoleCode)) {
                throw new BusinessException("不能修改当前登录用户自己的角色");
            }
        }

        // 角色变更时递增 token_version，使旧 token 失效
        List<String> existingRoleCodes = userRoleService.getRoleCodesByUserId(userId);
        String existingRoleCode = existingRoleCodes.isEmpty() ? null : existingRoleCodes.get(0);
        boolean roleChanged = !request.getRoleCode().equals(existingRoleCode);
        boolean preserveFactoryBinding = ("FACTORY_ADMIN".equals(request.getRoleCode())
            || "OFFICE_CATALOG_READER".equals(request.getRoleCode()))
            && !roleChanged && request.getFactoryCodes() == null;
        if (!preserveFactoryBinding) {
            requireFactoryBinding(request.getRoleCode(), request.getFactoryCodes());
        }

        if (request.getNickname() != null) {
            user.setNickname(request.getNickname());
        }
        if (request.getCompanyName() != null) {
            user.setCompanyName(request.getCompanyName());
        }
        if (request.getGroupName() != null) {
            user.setGroupName(request.getGroupName());
        }
        if (request.getViewFullCatalog() != null) {
            user.setViewFullCatalog(request.getViewFullCatalog());
        }
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);

        userRoleService.assignRole(userId, role.getRoleId());
        if (!preserveFactoryBinding) {
            userFactoryService.resetFactories(userId, request.getFactoryCodes());
        }

        if (roleChanged) {
            incrementTokenVersion(userId);
        }
        permissionService.clearPermissionCache(userId);

        return toResponse(user);
    }

    private void requireFactoryBinding(String roleCode, List<String> factoryCodes) {
        if ("FACTORY_ADMIN".equals(roleCode) && (factoryCodes == null
            || factoryCodes.stream().noneMatch(code -> code != null && !code.isBlank()))) {
            throw new BusinessException("工厂管理员至少需要关联一家工厂");
        }
        if ("OFFICE_CATALOG_READER".equals(roleCode) && (factoryCodes == null
            || factoryCodes.size() != 1 || factoryCodes.getFirst() == null || factoryCodes.getFirst().isBlank())) {
            throw new BusinessException("Office 目录读取服务须关联一家工厂");
        }
    }

    /**
     * 更新当前登录用户的偏好设置。
     *
     * <p>当前仅支持修改「显示全产品库（去重）」开关。口径（决策点①）：默认严格隔离，
     * 全库视图仅平台运营人员可通过用户管理接口为用户显式开启，非平台员工不可自助开启
     * （已开启者可自行关闭）。</p>
     *
     * @param userId  当前登录用户 ID
     * @param request 偏好更新请求
     * @return 更新后的用户信息
     */
    @Transactional
    public UserResponse updateMyPreferences(String userId, UserPreferenceUpdateRequest request) {
        assertCurrentUser(userId);
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        if (request.getViewFullCatalog() != null) {
            if (Boolean.TRUE.equals(request.getViewFullCatalog())
                    && !Boolean.TRUE.equals(user.getViewFullCatalog())
                    && !SecurityOperatorContext.isPlatformStaff()) {
                throw new BusinessException("全库视图需由平台运营人员开启");
            }
            user.setViewFullCatalog(request.getViewFullCatalog());
        }
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);
        return toResponse(user);
    }

    /**
     * 更新当前登录用户的资料（昵称）。
     *
     * @param userId  当前登录用户 ID
     * @param request 资料更新请求
     * @return 更新后的用户信息
     */
    @Transactional
    public UserResponse updateMyProfile(String userId, UserProfileUpdateRequest request) {
        assertCurrentUser(userId);
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        String oldNickname = user.getNickname() == null ? "" : user.getNickname();
        user.setNickname(request.getNickname().trim());
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);
        auditLogService.logUpdate("sys_user", userId,
            Map.of("nickname", oldNickname),
            Map.of("nickname", user.getNickname()),
            user.getUsername());
        return toResponse(user);
    }

    /**
     * 修改当前登录用户密码：校验原密码，成功后递增 token_version 使旧 token 失效（需重新登录）。
     *
     * @param userId  当前登录用户 ID
     * @param request 密码更新请求
     */
    @Transactional
    public void updateMyPassword(String userId, PasswordUpdateRequest request) {
        assertCurrentUser(userId);
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        if (!passwordEncoder.matches(request.getOldPassword(), user.getPasswordHash())) {
            throw new BusinessException("原密码错误");
        }
        user.setPasswordHash(passwordEncoder.encode(request.getNewPassword()));
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);
        incrementTokenVersion(userId);
        auditLogService.logUpdate("sys_user", userId,
            Map.of("password", "***"), Map.of("password", "***"), user.getUsername());
    }

    /**
     * 重置密码。
     *
     * @param userId      用户 ID
     * @param newPassword 新密码
     */
    @Transactional
    public void resetPassword(String userId, String newPassword) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);
        incrementTokenVersion(userId);
    }

    /**
     * 切换用户状态。
     *
     * @param userId 用户 ID
     * @param status 状态
     * @return 用户响应
     */
    @Transactional
    public UserResponse updateStatus(String userId, String status) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }

        // 禁止禁用当前登录用户自己
        if ("disabled".equals(status) && userId.equals(getCurrentUserId())) {
            throw new BusinessException("不能禁用当前登录用户");
        }

        user.setStatus(status);
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);

        // 禁用用户时使旧 token 失效
        if ("disabled".equals(status)) {
            incrementTokenVersion(userId);
        }

        return toResponse(user);
    }

    /**
     * 递增用户 token 版本号，使已签发的 JWT 失效。
     *
     * @param userId 用户 ID
     */
    private void incrementTokenVersion(String userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null) {
            return;
        }
        Integer version = user.getTokenVersion();
        user.setTokenVersion(version == null ? 1 : version + 1);
        user.setUpdatedAt(LocalDateTime.now());
        sysUserMapper.updateById(user);
    }

    /**
     * 获取当前登录用户 ID。
     *
     * @return 当前用户 ID；未登录返回 null
     */
    private String getCurrentUserId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || "anonymousUser".equals(authentication.getPrincipal())) {
            return null;
        }
        Object principal = authentication.getPrincipal();
        // SecurityUser 已携带 userId，优先直接获取，避免 toString() 不是用户名导致查询失败
        if (principal instanceof SecurityUser securityUser) {
            return securityUser.getUserId();
        }
        String username = principal.toString();
        SysUser user = sysUserMapper.selectByUsername(username);
        return user == null ? null : user.getUserId();
    }

    /**
     * 断言传入的 userId 属于当前登录用户。
     *
     * @param userId 用户 ID
     */
    private void assertCurrentUser(String userId) {
        String currentUserId = getCurrentUserId();
        if (currentUserId == null || !currentUserId.equals(userId)) {
            throw new BusinessException("只能操作当前登录用户自己的资料");
        }
    }

    private UserResponse toResponse(SysUser user) {
        List<String> roleCodes = userRoleService.getRoleCodesByUserId(user.getUserId());
        SysRole role = roleCodes.isEmpty() ? null : sysRoleMapper.selectByRoleCode(roleCodes.get(0));
        List<String> factoryCodes = userFactoryService.getFactoryCodesByUserId(user.getUserId());
        return toListResponse(user, role, factoryCodes);
    }

    /**
     * 按用户列表批量查询每个用户的第一个角色信息。
     *
     * @param userIds 用户 ID 列表
     * @return key 为用户 ID，value 为该用户的第一个角色
     */
    private Map<String, SysRole> batchGetRoleMap(List<String> userIds) {
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysUserRole> userRoles = sysUserRoleMapper.selectList(
            new QueryWrapper<SysUserRole>().in("user_id", userIds)
        );
        List<Long> roleIds = userRoles.stream()
            .map(SysUserRole::getRoleId)
            .distinct()
            .collect(Collectors.toList());
        Map<Long, SysRole> roleMap = roleIds.isEmpty()
            ? Collections.emptyMap()
            : sysRoleMapper.selectBatchIds(roleIds).stream()
                .collect(Collectors.toMap(SysRole::getRoleId, Function.identity(), (a, b) -> a));
        return userRoles.stream()
            .filter(ur -> roleMap.containsKey(ur.getRoleId()))
            .collect(Collectors.toMap(
                SysUserRole::getUserId,
                ur -> roleMap.get(ur.getRoleId()),
                (existing, replacement) -> existing
            ));
    }

    /**
     * 按用户列表批量查询每个用户关联的工厂编码。
     *
     * @param userIds 用户 ID 列表
     * @return key 为用户 ID，value 为该用户的工厂编码列表
     */
    private Map<String, List<String>> batchGetFactoryCodeMap(List<String> userIds) {
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysUserFactory> userFactories = sysUserFactoryMapper.selectList(
            new QueryWrapper<SysUserFactory>().in("user_id", userIds)
        );
        return userFactories.stream()
            .collect(Collectors.groupingBy(
                SysUserFactory::getUserId,
                Collectors.mapping(SysUserFactory::getFactoryCode, Collectors.toList())
            ));
    }

    private UserResponse toListResponse(SysUser user, SysRole role, List<String> factoryCodes) {
        UserResponse response = new UserResponse();
        response.setUserId(user.getUserId());
        response.setUsername(user.getUsername());
        response.setNickname(user.getNickname());
        response.setCompanyName(user.getCompanyName());
        response.setGroupName(user.getGroupName());
        response.setStatus(user.getStatus());
        response.setViewFullCatalog(user.getViewFullCatalog());
        response.setLastLoginAt(user.getLastLoginAt());
        response.setCreatedAt(user.getCreatedAt());
        response.setUpdatedAt(user.getUpdatedAt());
        if (role != null) {
            response.setRoleCode(role.getRoleCode());
            response.setRoleName(role.getRoleName());
        }
        response.setFactoryCodes(factoryCodes);
        return response;
    }
}
