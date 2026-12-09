// 连接页后端访问层：z-mcp servicehub 的服务、AK 与试调端点（Result 信封 {data,success,code,message}）。
const BASE = '/api/mcp/v1'

async function post(path, body) {
    const response = await fetch(`${BASE}${path}`, {
        method: 'POST',
        headers: {'Content-Type': 'application/json'},
        body: JSON.stringify(body ?? {}),
    })
    if (!response.ok) throw new Error(`HTTP ${response.status}`)
    const envelope = await response.json()
    if (!envelope || typeof envelope !== 'object' || envelope.success !== true) {
        throw new Error(envelope?.message || '请求失败')
    }
    return envelope.data
}

/** 服务分页清单（卡片字段，不带配置体）。status: DRAFT/PUBLISHED/DISABLED。 */
export function listServices({keyword, status, current = 1, size = 100} = {}) {
    return post('/service/page', {current, size, keyword, status})
}

/** 服务详情（含草稿与发布快照，快照形如 {baseUrl, tools:[{name,description,schema}]}）。 */
export function serviceDetail(code) {
    return post('/service/detail', {code})
}

/** 本人 AK 清单（脱敏，{akId,akName,akMasked,enable,...}）。 */
export function listAks() {
    return post('/ak/page', {})
}

/** 试调原始结果：status 为门面真实状态码，0 表示请求未发出。 */
export function tryCallTool({akId, toolName, arguments: args}) {
    return post('/service/try-call', {akId, toolName, arguments: args})
}

export function publishService(code) {
    return post('/service/publish', {code})
}

export function enableService(code) {
    return post('/service/enable', {code})
}

export function disableService(code) {
    return post('/service/disable', {code})
}
