package com.zifang.z.mcp.core.servicehub;

/**
 * 服务定义域业务错误号段与文案（号段 54xxx 保持一致）。
 * 错误不携带上游地址、凭据或密文。
 *
 * <p>z-mcp-core 不依赖 z-util-core（仓的依赖面纪律），所以这里自带 code+message，
 * 由 z-mcp-starter 的控制器映射到 {@code Result.fail} 信封。
 */
public enum ServiceHubStatusCode {

    /** 参数不合法 */
    PARAM_INVALID(54_001, "MCP 服务参数不合法"),
    /** 服务不存在或不属于当前租户 */
    NOT_FOUND(54_002, "MCP 服务不存在"),
    /** 编码已存在 */
    CODE_EXISTS(54_003, "MCP 服务编码已存在"),
    /** 工具名冲突 */
    TOOL_NAME_CONFLICT(54_004, "MCP 工具名已被占用（全局唯一）：%s"),
    /** 配置不合法 */
    CONFIG_INVALID(54_005, "MCP 服务配置不合法：%s"),
    /** Cookie 密钥缺失或无法解密 */
    CREDENTIAL_UNAVAILABLE(54_006, "MCP 上游凭据密钥未配置、版本不匹配或无法解密"),
    /** 操作需要有效租户和登录用户 */
    IDENTITY_REQUIRED(54_007, "MCP 服务操作需要有效租户和登录用户"),
    /** 尚未发布或快照为空 */
    NOT_PUBLISHED(54_008, "MCP 服务尚未发布或快照为空"),
    /** 凭据与鉴权方式不匹配或字段缺失 */
    AUTH_CREDENTIAL_REQUIRED(54_009, "MCP 上游凭据不完整：请补全与鉴权方式匹配的凭据字段"),
    /** 上游账密登录失败 */
    AUTH_LOGIN_FAILED(54_010, "MCP 上游账密登录失败"),
    /** 接入 AK 不存在、已停用或不属于本人 */
    AK_NOT_FOUND(54_011, "接入 AK 不存在、已停用或不属于当前用户"),
    /** 服务版本不存在 */
    VERSION_NOT_FOUND(54_012, "MCP 服务版本不存在或不属于该服务"),
    /** 已是当前版本 */
    ROLLBACK_CURRENT(54_013, "该版本已是当前线上版本，无需回滚"),
    /** 乐观锁冲突 */
    REVISION_CONFLICT(54_014, "服务配置已被其他人修改，请刷新后重试"),
    /** 非发布快照不可回滚 */
    VERSION_NOT_ROLLBACKABLE(54_015, "该记录不是发布快照，不能作为回滚目标");

    private final int code;
    private final String message;

    ServiceHubStatusCode(int code, String message) {
        this.code = code;
        this.message = message;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    /** 无参失败。 */
    public ServiceHubException fail() {
        return new ServiceHubException(code, message);
    }

    /** 带 %s 占位实参的失败（文案在抛出点定型，便于日志与前端直读）。 */
    public ServiceHubException fail(Object... params) {
        return new ServiceHubException(code, String.format(message, params));
    }
}
