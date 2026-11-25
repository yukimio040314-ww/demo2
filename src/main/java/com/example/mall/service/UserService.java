package com.example.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.mall.common.BusinessException;
import com.example.mall.dto.AddressRequests;
import com.example.mall.dto.AuthRequests;
import com.example.mall.dto.ProfileRequests;
import com.example.mall.entity.User;
import com.example.mall.entity.UserAddress;
import com.example.mall.mapper.UserAddressMapper;
import com.example.mall.mapper.UserMapper;
import com.example.mall.security.JwtUtil;
import com.example.mall.security.LoginUser;
import com.example.mall.vo.AuthResult;
import com.example.mall.vo.UserView;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

@Service
public class UserService {
    private final UserMapper userMapper;
    private final UserAddressMapper addressMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;

    public UserService(UserMapper userMapper, UserAddressMapper addressMapper, PasswordEncoder passwordEncoder, JwtUtil jwtUtil) {
        this.userMapper = userMapper;
        this.addressMapper = addressMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
    }

    @Transactional
    public AuthResult register(AuthRequests.Register request) {
        if (userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, request.username())) != null) throw new BusinessException("用户名已存在");
        User user = new User();
        user.setUsername(request.username());
        user.setPassword(passwordEncoder.encode(request.password()));
        user.setNickname(request.nickname());
        user.setRole("BUYER");
        user.setStatus(1);
        try {
            userMapper.insert(user);
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException("用户名已存在");
        }
        return issueToken(user);
    }

    public AuthResult login(AuthRequests.Login request) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getUsername, request.username()));
        if (user == null || user.getStatus() == null || user.getStatus() == 0 || !passwordEncoder.matches(request.password(), user.getPassword())) throw new BusinessException(401, "用户名或密码错误");
        if (request.role() != null && !request.role().isBlank() && !request.role().equals(user.getRole())) throw new BusinessException(403, "当前账号不是该身份");
        return issueToken(user);
    }

    private AuthResult issueToken(User user) {
        LoginUser loginUser = new LoginUser(user.getId(), user.getUsername(), user.getRole());
        return new AuthResult(jwtUtil.createToken(loginUser), toView(user));
    }

    public UserView view(Long userId) {
        User user = userMapper.selectById(userId);
        if (user == null) throw new BusinessException(404, "用户不存在");
        return toView(user);
    }

    @Transactional
    public UserView updateProfile(Long userId, ProfileRequests.Update request) {
        User user = userMapper.selectById(userId);
        if (user == null) throw new BusinessException(404, "用户不存在");
        user.setNickname(request.nickname()); user.setPhone(request.phone()); user.setEmail(request.email()); userMapper.updateById(user);
        return toView(user);
    }
    private UserView toView(User user) { return new UserView(user.getId(), user.getUsername(), user.getNickname(), user.getRole(), user.getPhone(), user.getEmail()); }
    public List<UserAddress> addresses(Long userId) { return addressMapper.selectList(new LambdaQueryWrapper<UserAddress>().eq(UserAddress::getUserId, userId).orderByDesc(UserAddress::getIsDefault).orderByDesc(UserAddress::getId)); }

    @Transactional
    public UserAddress saveAddress(Long userId, Long id, AddressRequests.Save request) {
        // 新增时先构造空实体，不能走归属校验（否则 userId 为 null 会被判成"他人地址"而 403）
        UserAddress address;
        if (id == null) {
            address = new UserAddress();
        } else {
            address = addressMapper.selectById(id);
            if (address == null) throw new BusinessException(404, "地址不存在");
            if (!userId.equals(address.getUserId())) throw new BusinessException(403, "无权操作该地址");
        }
        address.setUserId(userId); address.setReceiver(request.receiver()); address.setPhone(request.phone()); address.setProvince(request.province()); address.setCity(request.city()); address.setDistrict(request.district()); address.setDetail(request.detail()); address.setIsDefault(Boolean.TRUE.equals(request.defaultAddress()) ? 1 : 0);
        if (address.getIsDefault() == 1) addressMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<UserAddress>().eq(UserAddress::getUserId, userId).set(UserAddress::getIsDefault, 0));
        if (address.getId() == null) addressMapper.insert(address); else addressMapper.updateById(address);
        return address;
    }

    public void deleteAddress(Long userId, Long id) { UserAddress address = addressMapper.selectById(id); if (address == null || !userId.equals(address.getUserId())) throw new BusinessException(403, "无权操作该地址"); addressMapper.deleteById(id); }
}