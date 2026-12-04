# LingoLens 用户登录与鉴权：先把移动端身份钉牢

## 背景

LingoLens 表面上是一个拍照识物和背单词的应用，但真正进入业务闭环之前，第一件事不是接入 AI，而是把用户身份稳定下来。后续的扫描词本、记忆宫殿、复习进度、语言偏好，都必须归属到同一个后端用户主键 `users.id`。如果登录态不稳定，后面的业务数据即使写入了数据库，也无法形成可靠的个人学习记录。

这一块对应的核心流程图在：

- `interface/core-business-logic/01-user-auth.zh.puml`
- `interface/core-business-logic/01-user-auth.en.puml`
- `interface/core-business-logic/01-user-auth.ja.puml`

## 功能目标

用户体系承担了四个目标：

- 支持注册、登录、退出登录。
- 支持通过 `user_id`、昵称或邮箱登录。
- 为 `/api/**` 业务接口提供统一鉴权。
- 保存用户语言偏好，作为后续单词卡多语言投影的依据。

这里有一个重要边界：Spring Security 层面并没有做复杂权限模型，而是整体 `permitAll`。真正决定移动端业务接口是否登录的是 `UserTokenInterceptor`。

## 注册流程怎么实现

注册入口是 `/lingolens/user/register`，主要链路在 `UserAuthServiceImpl.register` 和 `UserAuthManager.registerUser`。

流程可以拆成几步：

1. 解析 JSON。
2. 做 JSR303 校验。
3. 做业务校验，例如昵称不能为空、头像不能为空、昵称不能是 8 位纯数字。
4. 对昵称加 Redis 分布式锁。
5. 查数据库确认昵称未被占用。
6. 生成内部主键 `id` 和面向用户展示的 8 位 `user_id`。
7. 用 BCrypt 加密密码。
8. 插入 `users` 表。

关键点是注册锁：

```java
return redisDistributedLock.execute(
        RedisKeyConstant.USER_REGISTER_NICKNAME_LOCK,
        REGISTER_LOCK_TTL,
        () -> {
            if (userAuthManager.nicknameExists(nickname)) {
                return buildRegisterFailResponse("nickname already exists");
            }
            userAuthManager.registerUser(request);
            return buildRegisterSuccessResponse();
        },
        nickname);
```

数据库唯一约束仍然需要保留，但 Redis 锁能把并发注册同一个昵称时的体验变得更可控。否则业务层可能只能捕获数据库异常，再把异常翻译成用户能理解的提示。

## 登录流程怎么实现

登录入口是 `/lingolens/user/login`。登录不是只校验 JWT，而是先校验账号密码，再签发 token。

账号查找顺序在 `UserAuthManager.findByAccount` 中：

- 先按 `user_id` 查。
- 再按 `nickname` 查。
- 最后按 `email` 查。

密码用 Spring Security 的 `BCryptPasswordEncoder` 校验：

```java
public boolean passwordMatches(String rawPassword, String passwordHash) {
    return passwordEncoder.matches(rawPassword, passwordHash);
}
```

登录成功后，后端会做两件事：

1. 生成一个 HS256 JWT。
2. 把 token 写入 Redis，值为 `users.id`。

```java
public String issueToken(Long userId) {
    String token = jwtTokenProvider.createToken(userId, TOKEN_TTL);
    stringRedisTemplate.opsForValue().set(
            RedisKeyConstant.AUTH_TOKEN.key(token),
            String.valueOf(userId),
            TOKEN_TTL);
    return token;
}
```

JWT 的 payload 中有 `sub`、`iat`、`exp`，但真实登录态不是只看 JWT 自身，而是看 Redis 中是否存在 `auth:token:{token}`。这个设计让退出登录变得简单：删 Redis key 即可。

## 业务接口鉴权怎么实现

`WebMvcConfig` 注册了 `UserTokenInterceptor`，拦截 `/api/**`：

```java
registry.addInterceptor(userTokenInterceptor)
        .addPathPatterns("/api/**")
        .excludePathPatterns("/api/user/auth/**");
```

实际项目中，注册和登录路径是 `/lingolens/user/register`、`/lingolens/user/login`，它们天然不在 `/api/**` 下，所以不会被该拦截器挡住。

拦截器做的事情很直接：

1. OPTIONS 请求直接放行。
2. 从 `Authorization: Bearer ...` 或 `token` header 中取 token。
3. 到 Redis 读取 `auth:token:{token}`。
4. 读不到就返回统一失败响应。
5. 读到后写入 `UserContext`。
6. 请求结束时清理 `UserContext`。

```java
String userIdValue = stringRedisTemplate.opsForValue().get(RedisKeyConstant.AUTH_TOKEN.key(token));
if (!StringUtils.hasText(userIdValue)) {
    writeAuthFail(response, "login expired, please login again");
    return false;
}
UserContext.setUserId(Long.valueOf(userIdValue));
```

这里的 `UserContext` 是后续所有业务模块拿当前用户的入口。比如扫描、记忆宫殿、复习、首页都不需要重复解析 token，只需要调用 `UserContext.getUserId()`。

## 用户偏好为什么放在这一层

用户偏好看起来不是登录功能，但它决定了后续单词卡展示的语言方向：

- `source_language`
- `target_language`
- `ui_language`
- `theme_mode`

例如用户偏好是 `zh-CN -> ja`，那么同一个 `word_assets.word_key = mug` 会投影成日语学习词和中文释义。这个偏好由 `UserPreferenceManager` 读取，后续 `WordAssetLocalizer`、`ReviewManager`、`MemoryPalaceManager` 都会依赖它。

也就是说，用户模块不仅提供身份，还提供“这个用户怎么看词卡”的上下文。

## 核心技术点

### 1. JWT 负责格式，Redis 负责状态

JWT 本身是无状态的。如果只依赖 JWT，退出登录就会比较尴尬，除非引入黑名单或等待过期。LingoLens 的做法是让 JWT 作为客户端携带的 token 格式，Redis 作为登录态事实来源。

好处：

- 退出登录就是删除 Redis key。
- 服务端可以主动让 token 失效。
- token 和用户主键的映射查询很快。

代价：

- 每个业务请求都要访问 Redis。
- Redis 不可用会影响鉴权。

对这个项目来说，Redis 本来已经用于分布式锁和词资产缓存，因此把登录态也放进去是合理的。

### 2. 业务拦截器比复杂安全配置更贴近当前阶段

项目当前没有后台角色权限、资源级 ACL 或 OAuth2 需求。移动端只需要判断“是否登录”和“当前用户是谁”。因此用 `HandlerInterceptor` 拦截 `/api/**`，比一开始就搭复杂的 Spring Security 权限模型更轻。

### 3. 注册防重提前到 Redis 锁

数据库唯一索引是最后防线，但用户体验不应依赖数据库异常。Redis 锁能让业务逻辑先串行化，再返回清晰错误。

### 4. `UserContext` 必须及时清理

`UserContext` 一般基于 `ThreadLocal`。如果请求结束不清理，线程复用时可能串用户。`afterCompletion` 中清理是必要动作：

```java
public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
    UserContext.clear();
}
```

## 遇到的问题与解决方案

### 问题 1：只有账号能力，没有业务闭环

早期完成了注册、登录、个人信息页，但这还不能证明 LingoLens 的核心业务成立。因为真正的产品链路是：

```text
拍照识词 -> 存词 -> 复习 -> 首页统计
```

解决方式不是在用户模块里继续堆功能，而是把用户主键、token、偏好做稳，让后续模块都能复用同一个身份上下文。

### 问题 2：Spring Security permitAll 容易让鉴权边界不清晰

项目中 `SecurityConfig` 是 `anyRequest().permitAll()`。如果只看这段配置，容易误以为所有接口都不鉴权。

实际解决方式是明确区分：

- Spring Security 只负责关闭默认登录、HTTP Basic、CSRF 等框架行为。
- 业务登录态由 `UserTokenInterceptor` 控制。
- 只要路径在 `/api/**`，就必须有 Redis token。

这类设计需要在文档里写清楚，否则后续维护者容易误判安全边界。

### 问题 3：退出登录不能只靠 JWT 过期

如果只签发 JWT，用户点退出后 token 仍然可能在过期前可用。LingoLens 通过 Redis token 映射解决这个问题：

```java
public void logout(String token) {
    if (StringUtils.hasText(token)) {
        stringRedisTemplate.delete(RedisKeyConstant.AUTH_TOKEN.key(token));
    }
}
```

### 问题 4：昵称和邮箱要兼顾唯一性与更新体验

注册时校验昵称唯一。更新资料时也要避免把昵称或邮箱改成别人的：

```java
if (nicknameUser != null && !id.equals(nicknameUser.getId())) {
    throw new BizException("nickname already exists");
}
```

这类逻辑虽然小，但它保证了“登录账号”不会因为资料更新而产生冲突。

## 后续可以优化什么

- 给 token 增加设备维度，支持多端登录管理。
- 对登录失败次数做限流，避免密码暴力尝试。
- 为 `UserTokenInterceptor` 增加接口级审计日志，例如 userPkId、uri、traceId。
- 如果后台管理权限变复杂，再引入角色权限模型，而不是提前过度设计。

## 小结

用户登录与鉴权模块不是 LingoLens 最显眼的功能，但它是整个系统的地基。后续扫描、词资产、记忆宫殿、复习状态都依赖 `UserContext.getUserId()`。这里最关键的设计不是“生成一个 JWT”，而是把 JWT、Redis 登录态、业务拦截器和用户偏好串成一条稳定链路。

