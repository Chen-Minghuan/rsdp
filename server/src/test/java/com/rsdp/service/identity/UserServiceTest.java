package com.rsdp.service.identity;

import com.rsdp.service.system.AuditLogService;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.rsdp.dto.request.UserCreateRequest;
import com.rsdp.dto.request.UserUpdateRequest;
import com.rsdp.dto.response.UserResponse;
import com.rsdp.entity.SysRole;
import com.rsdp.entity.SysUser;
import com.rsdp.entity.SysUserFactory;
import com.rsdp.entity.SysUserRole;
import com.rsdp.exception.BusinessException;
import com.rsdp.mapper.SysRoleMapper;
import com.rsdp.mapper.SysUserFactoryMapper;
import com.rsdp.mapper.SysUserMapper;
import com.rsdp.mapper.SysUserRoleMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link UserService} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private SysUserMapper sysUserMapper;

    @Mock
    private SysRoleMapper sysRoleMapper;

    @Mock
    private SysUserRoleMapper sysUserRoleMapper;

    @Mock
    private SysUserFactoryMapper sysUserFactoryMapper;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private UserRoleService userRoleService;

    @Mock
    private UserFactoryService userFactoryService;

    @Mock
    private PermissionService permissionService;

    @Mock
    private InviteService inviteService;

    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private UserService userService;

    @BeforeEach
    void setUp() {
        lenient().when(sysUserMapper.selectByUsername(anyString()))
            .thenAnswer(invocation -> {
                String username = invocation.getArgument(0);
                return buildUser(username, "designer", "设计师");
            });
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authenticateAs(String userId) {
        var auth = new UsernamePasswordAuthenticationToken(
            userId, null, List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_DESIGNER")));
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    @Test
    void listUsers_shouldBatchMapRolesAndFactories() {
        SysUser admin = buildUser("USER-001", "admin", "管理员");
        SysUser factoryUser = buildUser("USER-002", "factory", "工厂用户");
        Page<SysUser> userPage = new Page<>(1, 10, 2);
        userPage.setRecords(List.of(admin, factoryUser));

        when(sysUserMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(userPage);

        SysRole adminRole = buildRole(1L, "ADMIN", "管理员");
        SysRole factoryRole = buildRole(2L, "FACTORY_ADMIN", "工厂管理员");
        when(sysUserRoleMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(
            buildUserRole("USER-001", 1L),
            buildUserRole("USER-002", 2L)
        ));
        when(sysRoleMapper.selectBatchIds(List.of(1L, 2L))).thenReturn(List.of(adminRole, factoryRole));

        when(sysUserFactoryMapper.selectList(any(QueryWrapper.class))).thenReturn(List.of(
            buildUserFactory("USER-002", "F001"),
            buildUserFactory("USER-002", "F002")
        ));

        Page<UserResponse> result = userService.listUsers(1, 10, null);

        assertThat(result.getTotal()).isEqualTo(2);
        List<UserResponse> records = result.getRecords();
        assertThat(records).hasSize(2);

        UserResponse adminResponse = records.get(0);
        assertThat(adminResponse.getUserId()).isEqualTo("USER-001");
        assertThat(adminResponse.getRoleCode()).isEqualTo("ADMIN");
        assertThat(adminResponse.getRoleName()).isEqualTo("管理员");
        assertThat(adminResponse.getFactoryCodes()).isEmpty();

        UserResponse factoryResponse = records.get(1);
        assertThat(factoryResponse.getUserId()).isEqualTo("USER-002");
        assertThat(factoryResponse.getRoleCode()).isEqualTo("FACTORY_ADMIN");
        assertThat(factoryResponse.getRoleName()).isEqualTo("工厂管理员");
        assertThat(factoryResponse.getFactoryCodes()).containsExactly("F001", "F002");

        verify(sysUserRoleMapper).selectList(argThat(wrapper -> wrapper instanceof QueryWrapper));
        verify(sysUserFactoryMapper).selectList(argThat(wrapper -> wrapper instanceof QueryWrapper));
    }

    @Test
    void listUsers_whenNoRolesAndFactories_shouldReturnEmptyLists() {
        SysUser plainUser = buildUser("USER-003", "plain", "普通用户");
        Page<SysUser> userPage = new Page<>(1, 10, 1);
        userPage.setRecords(List.of(plainUser));

        when(sysUserMapper.selectPage(any(Page.class), any(QueryWrapper.class))).thenReturn(userPage);
        when(sysUserRoleMapper.selectList(any(QueryWrapper.class))).thenReturn(Collections.emptyList());
        when(sysUserFactoryMapper.selectList(any(QueryWrapper.class))).thenReturn(Collections.emptyList());

        Page<UserResponse> result = userService.listUsers(1, 10, null);

        assertThat(result.getRecords()).hasSize(1);
        UserResponse response = result.getRecords().get(0);
        assertThat(response.getRoleCode()).isNull();
        assertThat(response.getRoleName()).isNull();
        assertThat(response.getFactoryCodes()).isEmpty();
    }

    @Test
    void createUser_shouldPersistCompanyAndGroup() {
        UserCreateRequest request = new UserCreateRequest();
        request.setUsername("newbie");
        request.setPassword("secret123");
        request.setRoleCode("DESIGNER");
        request.setCompanyName("示例设计工作室");
        request.setGroupName("方案一组");

        when(sysUserMapper.selectByUsername("newbie")).thenReturn(null);
        when(sysRoleMapper.selectByRoleCode("DESIGNER")).thenReturn(buildRole(3L, "DESIGNER", "设计师"));
        when(passwordEncoder.encode("secret123")).thenReturn("hash");
        when(inviteService.generateUniqueInviteCode()).thenReturn("WXYZ2345");
        when(userRoleService.getRoleCodesByUserId(anyString())).thenReturn(List.of("DESIGNER"));
        when(userFactoryService.getFactoryCodesByUserId(anyString())).thenReturn(List.of());

        UserResponse response = userService.createUser(request);

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(sysUserMapper).insert(captor.capture());
        assertThat(captor.getValue().getCompanyName()).isEqualTo("示例设计工作室");
        assertThat(captor.getValue().getGroupName()).isEqualTo("方案一组");
        assertThat(captor.getValue().getInviteCode()).isEqualTo("WXYZ2345");
        assertThat(response.getCompanyName()).isEqualTo("示例设计工作室");
        assertThat(response.getGroupName()).isEqualTo("方案一组");
    }

    @Test
    void createFactoryAdmin_shouldRequireFactoryEvenWhenCompanyNameIsSet() {
        UserCreateRequest request = new UserCreateRequest();
        request.setUsername("weihao-product");
        request.setRoleCode("FACTORY_ADMIN");
        request.setCompanyName("伟豪");
        request.setFactoryCodes(List.of(" "));
        when(sysUserMapper.selectByUsername("weihao-product")).thenReturn(null);
        when(sysRoleMapper.selectByRoleCode("FACTORY_ADMIN"))
            .thenReturn(buildRole(2L, "FACTORY_ADMIN", "工厂管理员"));

        assertThatThrownBy(() -> userService.createUser(request))
            .hasMessage("工厂管理员至少需要关联一家工厂");
        verify(sysUserMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void editingFactoryAdminCompany_shouldPreserveBindingWhenFactoriesAreOmitted() {
        String userId = "USER-FACTORY";
        when(sysUserMapper.selectById(userId)).thenReturn(buildUser(userId, "weihao-product", "伟豪录入员"));
        when(sysRoleMapper.selectByRoleCode("FACTORY_ADMIN"))
            .thenReturn(buildRole(2L, "FACTORY_ADMIN", "工厂管理员"));
        when(userRoleService.getRoleCodesByUserId(userId)).thenReturn(List.of("FACTORY_ADMIN"));
        when(userFactoryService.getFactoryCodesByUserId(userId)).thenReturn(List.of("B001"));
        UserUpdateRequest request = new UserUpdateRequest();
        request.setRoleCode("FACTORY_ADMIN");
        request.setCompanyName("伟豪");

        assertThat(userService.updateUser(userId, request).getFactoryCodes()).containsExactly("B001");
        verify(userFactoryService, never()).resetFactories(eq(userId), any());

        request.setFactoryCodes(List.of());
        assertThatThrownBy(() -> userService.updateUser(userId, request))
            .hasMessage("工厂管理员至少需要关联一家工厂");
    }

    @Test
    void updateUser_shouldUpdateCompanyAndGroupWhenProvided() {
        SysUser existing = buildUser("USER-009", "designer", "设计师");
        existing.setCompanyName("旧企业");
        existing.setGroupName("旧组");
        when(sysUserMapper.selectById("USER-009")).thenReturn(existing);
        when(sysRoleMapper.selectByRoleCode("DESIGNER")).thenReturn(buildRole(3L, "DESIGNER", "设计师"));
        when(userRoleService.getRoleCodesByUserId("USER-009")).thenReturn(List.of("DESIGNER"));
        when(userFactoryService.getFactoryCodesByUserId("USER-009")).thenReturn(List.of());

        UserUpdateRequest request = new UserUpdateRequest();
        request.setRoleCode("DESIGNER");
        request.setCompanyName("新企业");
        request.setGroupName("新组");

        UserResponse response = userService.updateUser("USER-009", request);

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(sysUserMapper, atLeastOnce()).updateById(captor.capture());
        assertThat(captor.getValue().getCompanyName()).isEqualTo("新企业");
        assertThat(captor.getValue().getGroupName()).isEqualTo("新组");
        assertThat(response.getCompanyName()).isEqualTo("新企业");
        assertThat(response.getGroupName()).isEqualTo("新组");
    }

    @Test
    void updateUser_shouldKeepCompanyAndGroupWhenNotProvided() {
        SysUser existing = buildUser("USER-010", "designer", "设计师");
        existing.setCompanyName("旧企业");
        existing.setGroupName("旧组");
        when(sysUserMapper.selectById("USER-010")).thenReturn(existing);
        when(sysRoleMapper.selectByRoleCode("DESIGNER")).thenReturn(buildRole(3L, "DESIGNER", "设计师"));
        when(userRoleService.getRoleCodesByUserId("USER-010")).thenReturn(List.of("DESIGNER"));
        when(userFactoryService.getFactoryCodesByUserId("USER-010")).thenReturn(List.of());

        UserUpdateRequest request = new UserUpdateRequest();
        request.setRoleCode("DESIGNER");

        UserResponse response = userService.updateUser("USER-010", request);

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(sysUserMapper, atLeastOnce()).updateById(captor.capture());
        assertThat(captor.getValue().getCompanyName()).isEqualTo("旧企业");
        assertThat(captor.getValue().getGroupName()).isEqualTo("旧组");
        assertThat(response.getCompanyName()).isEqualTo("旧企业");
        assertThat(response.getGroupName()).isEqualTo("旧组");
    }

    @Test
    void updateUser_shouldIncrementTokenVersionWhenRoleChanged() {
        SysUser existing = buildUser("USER-011", "designer", "设计师");
        when(sysUserMapper.selectById("USER-011")).thenReturn(existing);
        when(sysRoleMapper.selectByRoleCode("EDITOR")).thenReturn(buildRole(4L, "EDITOR", "编辑"));
        when(userRoleService.getRoleCodesByUserId("USER-011")).thenReturn(List.of("DESIGNER"));
        when(userFactoryService.getFactoryCodesByUserId("USER-011")).thenReturn(List.of());

        UserUpdateRequest request = new UserUpdateRequest();
        request.setRoleCode("EDITOR");

        userService.updateUser("USER-011", request);

        // updateUser 自身写一次，incrementTokenVersion 再写一次，最终 tokenVersion 应从 null 递增为 1
        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(sysUserMapper, times(2)).updateById(captor.capture());
        assertThat(captor.getValue().getTokenVersion()).isEqualTo(1);
    }

    @Test
    void updateUser_shouldNotIncrementTokenVersionWhenRoleUnchanged() {
        SysUser existing = buildUser("USER-012", "designer", "设计师");
        existing.setTokenVersion(2);
        when(sysUserMapper.selectById("USER-012")).thenReturn(existing);
        when(sysRoleMapper.selectByRoleCode("DESIGNER")).thenReturn(buildRole(3L, "DESIGNER", "设计师"));
        when(userRoleService.getRoleCodesByUserId("USER-012")).thenReturn(List.of("DESIGNER"));
        when(userFactoryService.getFactoryCodesByUserId("USER-012")).thenReturn(List.of());

        UserUpdateRequest request = new UserUpdateRequest();
        request.setRoleCode("DESIGNER");

        userService.updateUser("USER-012", request);

        // 角色未变更：只写一次，tokenVersion 保持 2
        verify(sysUserMapper, times(1)).updateById(any(SysUser.class));
        assertThat(existing.getTokenVersion()).isEqualTo(2);
    }

    @Test
    void resetPassword_shouldIncrementTokenVersion() {
        SysUser existing = buildUser("USER-013", "designer", "设计师");
        existing.setTokenVersion(0);
        when(sysUserMapper.selectById("USER-013")).thenReturn(existing);
        when(passwordEncoder.encode("newPass123")).thenReturn("encoded-hash");

        userService.resetPassword("USER-013", "newPass123");

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(sysUserMapper, times(2)).updateById(captor.capture());
        SysUser saved = captor.getValue();
        assertThat(saved.getPasswordHash()).isEqualTo("encoded-hash");
        assertThat(saved.getTokenVersion()).isEqualTo(1);
    }

    @Test
    void updateStatus_disabled_shouldIncrementTokenVersion() {
        SysUser existing = buildUser("USER-014", "designer", "设计师");
        existing.setTokenVersion(5);
        when(sysUserMapper.selectById("USER-014")).thenReturn(existing);
        when(userRoleService.getRoleCodesByUserId("USER-014")).thenReturn(List.of("DESIGNER"));
        when(userFactoryService.getFactoryCodesByUserId("USER-014")).thenReturn(List.of());

        UserResponse response = userService.updateStatus("USER-014", "disabled");

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(sysUserMapper, times(2)).updateById(captor.capture());
        assertThat(captor.getValue().getTokenVersion()).isEqualTo(6);
        assertThat(response.getStatus()).isEqualTo("disabled");
    }

    @Test
    void updateMyProfile_shouldUpdateNicknameAndAudit() {
        authenticateAs("USER-015");
        SysUser existing = buildUser("USER-015", "designer", "旧昵称");
        when(sysUserMapper.selectById("USER-015")).thenReturn(existing);
        when(userRoleService.getRoleCodesByUserId("USER-015")).thenReturn(List.of("DESIGNER"));
        when(userFactoryService.getFactoryCodesByUserId("USER-015")).thenReturn(List.of());

        com.rsdp.dto.request.UserProfileUpdateRequest request = new com.rsdp.dto.request.UserProfileUpdateRequest();
        request.setNickname("新昵称");

        UserResponse response = userService.updateMyProfile("USER-015", request);

        assertThat(response.getNickname()).isEqualTo("新昵称");
        verify(sysUserMapper).updateById(any(SysUser.class));
        verify(auditLogService).logUpdate(eq("sys_user"), eq("USER-015"), any(), any(), eq("designer"));
    }

    @Test
    void updateMyPassword_shouldRejectWrongOldPassword() {
        authenticateAs("USER-016");
        SysUser existing = buildUser("USER-016", "designer", "设计师");
        existing.setPasswordHash("old-hash");
        when(sysUserMapper.selectById("USER-016")).thenReturn(existing);
        when(passwordEncoder.matches("wrong", "old-hash")).thenReturn(false);

        com.rsdp.dto.request.PasswordUpdateRequest request = new com.rsdp.dto.request.PasswordUpdateRequest();
        request.setOldPassword("wrong");
        request.setNewPassword("newPass123");

        assertThatThrownBy(() -> userService.updateMyPassword("USER-016", request))
            .isInstanceOf(BusinessException.class)
            .hasMessageContaining("原密码错误");
        verify(sysUserMapper, never()).updateById(any(SysUser.class));
    }

    @Test
    void updateMyPassword_shouldEncodeAndIncrementTokenVersion() {
        authenticateAs("USER-017");
        SysUser existing = buildUser("USER-017", "designer", "设计师");
        existing.setPasswordHash("old-hash");
        existing.setTokenVersion(0);
        when(sysUserMapper.selectById("USER-017")).thenReturn(existing);
        when(passwordEncoder.matches("oldPass123", "old-hash")).thenReturn(true);
        when(passwordEncoder.encode("newPass123")).thenReturn("new-hash");

        com.rsdp.dto.request.PasswordUpdateRequest request = new com.rsdp.dto.request.PasswordUpdateRequest();
        request.setOldPassword("oldPass123");
        request.setNewPassword("newPass123");

        userService.updateMyPassword("USER-017", request);

        ArgumentCaptor<SysUser> captor = ArgumentCaptor.forClass(SysUser.class);
        verify(sysUserMapper, times(2)).updateById(captor.capture());
        assertThat(captor.getValue().getTokenVersion()).isEqualTo(1);
        verify(auditLogService).logUpdate(eq("sys_user"), eq("USER-017"), any(), any(), eq("designer"));
    }

    private SysUser buildUser(String userId, String username, String nickname) {
        SysUser user = new SysUser();
        user.setUserId(userId);
        user.setUsername(username);
        user.setNickname(nickname);
        user.setStatus("active");
        user.setViewFullCatalog(false);
        return user;
    }

    private SysRole buildRole(Long roleId, String roleCode, String roleName) {
        SysRole role = new SysRole();
        role.setRoleId(roleId);
        role.setRoleCode(roleCode);
        role.setRoleName(roleName);
        return role;
    }

    private SysUserRole buildUserRole(String userId, Long roleId) {
        SysUserRole userRole = new SysUserRole();
        userRole.setUserId(userId);
        userRole.setRoleId(roleId);
        return userRole;
    }

    private SysUserFactory buildUserFactory(String userId, String factoryCode) {
        SysUserFactory userFactory = new SysUserFactory();
        userFactory.setUserId(userId);
        userFactory.setFactoryCode(factoryCode);
        return userFactory;
    }
}
