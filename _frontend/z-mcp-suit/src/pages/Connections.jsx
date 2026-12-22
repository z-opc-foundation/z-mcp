import { useCallback, useEffect, useMemo, useState } from 'react'
import { App, Button, Card, Descriptions, Empty, Input, List, Select, Space, Splitter, Table, Tabs, Tag, Typography } from 'antd'
import { PlayCircleOutlined, ReloadOutlined } from '@ant-design/icons'
import {
    disableService,
    enableService,
    listAks,
    listServices,
    publishService,
    serviceDetail,
    tryCallTool,
} from '../services/mcpService'
import { buildArguments, prettyBody, statusTag, toolParams } from './connections-helpers'

const { Title, Paragraph, Text } = Typography

const STATUS_TAG = {
    DRAFT: {color: 'gold', label: '草稿'},
    PUBLISHED: {color: 'green', label: '已发布'},
    DISABLED: {color: 'red', label: '已停用'},
}

function StatusTag({status}) {
    const meta = STATUS_TAG[status] || {color: 'default', label: status || '未知'}
    return <Tag color={meta.color}>{meta.label}</Tag>
}

/** 连接市场：左服务清单 + 右详情（工具表 + 在线试调）。 */
function MarketTab() {
    const {message} = App.useApp()
    const [services, setServices] = useState([])
    const [loading, setLoading] = useState(true)
    const [failed, setFailed] = useState('')
    const [keyword, setKeyword] = useState('')
    const [selectedCode, setSelectedCode] = useState(null)
    const [detail, setDetail] = useState(null)
    const [detailLoading, setDetailLoading] = useState(false)
    const [aks, setAks] = useState([])
    const [tryTool, setTryTool] = useState(null)
    const [tryValues, setTryValues] = useState({})
    const [tryAkId, setTryAkId] = useState(undefined)
    const [tryError, setTryError] = useState('')
    const [running, setRunning] = useState(false)
    const [result, setResult] = useState(null)

    const load = useCallback(async () => {
        setLoading(true)
        setFailed('')
        try {
            const page = await listServices({status: 'PUBLISHED', keyword: keyword.trim() || undefined})
            setServices(page?.records ?? [])
        } catch (error) {
            setFailed(error instanceof Error ? error.message : '连接服务加载失败')
        } finally {
            setLoading(false)
        }
    }, [keyword])

    useEffect(() => {
        load()
    }, [load])

    useEffect(() => {
        listAks().then((records) => setAks((records ?? []).filter((ak) => ak.enable))).catch(() => setAks([]))
    }, [])

    useEffect(() => {
        if (!selectedCode) {
            setDetail(null)
            return
        }
        let mounted = true
        setDetailLoading(true)
        setTryTool(null)
        setResult(null)
        serviceDetail(selectedCode)
            .then((info) => {
                if (mounted) setDetail(info)
            })
            .catch((error) => {
                if (mounted) message.error(error instanceof Error ? error.message : '服务详情加载失败')
            })
            .finally(() => {
                if (mounted) setDetailLoading(false)
            })
        return () => {
            mounted = false
        }
    }, [selectedCode, message])

    // 选中项失效（搜索收窄）时回落到清单第一个
    useEffect(() => {
        if (loading) return
        if (!services.some((item) => item.code === selectedCode)) {
            setSelectedCode(services[0]?.code ?? null)
        }
    }, [loading, services, selectedCode])

    const tools = useMemo(() => {
        const config = detail?.publishedConfig && Object.keys(detail.publishedConfig).length > 0
            ? detail.publishedConfig
            : detail?.draftConfig
        return Array.isArray(config?.tools) ? config.tools : []
    }, [detail])

    const openTry = (tool) => {
        setTryTool(tool)
        setTryValues({})
        setTryError('')
        setResult(null)
    }

    const run = async () => {
        if (!tryAkId) {
            setTryError('请选择 AK')
            return
        }
        if (!tryTool) {
            setTryError('请选择工具')
            return
        }
        let args
        try {
            args = buildArguments(toolParams(tryTool), tryValues)
        } catch (error) {
            setTryError(error.message)
            return
        }
        setTryError('')
        setRunning(true)
        try {
            setResult(await tryCallTool({akId: tryAkId, toolName: tryTool.name, arguments: args}))
        } catch (error) {
            message.error(error instanceof Error ? error.message : '试调请求失败')
        } finally {
            setRunning(false)
        }
    }

    const params = tryTool ? toolParams(tryTool) : []
    const tryTag = result ? statusTag(result) : null

    return (
        <Splitter style={{height: 'calc(100vh - 220px)', minHeight: 480}}>
            <Splitter.Panel defaultSize={320} min={240} max={460}>
                <Card
                    size="small"
                    title="已发布服务"
                    extra={<Button size="small" icon={<ReloadOutlined/>} loading={loading} onClick={() => load()}>刷新</Button>}
                    styles={{body: {padding: 0}}}
                >
                    <div style={{padding: 8}}>
                        <Input.Search
                            placeholder="搜索名称 / 编码 / 说明"
                            allowClear
                            onSearch={(value) => setKeyword(value)}
                        />
                    </div>
                    {failed ? (
                        <div style={{padding: 16}}>
                            <Paragraph type="danger">{failed}</Paragraph>
                            <Button size="small" onClick={() => load()}>重试</Button>
                        </div>
                    ) : services.length === 0 && !loading ? (
                        <Empty description="还没有可用的连接服务" style={{padding: 24}}/>
                    ) : (
                        <List
                            loading={loading}
                            dataSource={services}
                            renderItem={(item) => (
                                <List.Item
                                    style={{
                                        cursor: 'pointer',
                                        padding: '8px 16px',
                                        background: item.code === selectedCode ? '#e6f4ff' : undefined,
                                    }}
                                    onClick={() => setSelectedCode(item.code)}
                                >
                                    <List.Item.Meta
                                        title={<Text strong={item.code === selectedCode}>{item.name}</Text>}
                                        description={
                                            <Text type="secondary" style={{fontSize: 12}}>
                                                {item.code} · {item.toolCount} 个工具
                                            </Text>
                                        }
                                    />
                                </List.Item>
                            )}
                        />
                    )}
                </Card>
            </Splitter.Panel>
            <Splitter.Panel>
                <div style={{padding: '0 0 0 12px', minWidth: 0}}>
                    {!detail ? (
                        <Card loading={detailLoading}>
                            <Empty description={selectedCode ? '详情加载中' : '从左侧选择一个连接服务'}/>
                        </Card>
                    ) : (
                        <Space direction="vertical" size="middle" style={{width: '100%', minWidth: 0}}>
                            <Card size="small" loading={detailLoading}>
                                <Title level={5} style={{marginTop: 0}}>{detail.name}</Title>
                                {detail.description ? (
                                    <Paragraph type="secondary" style={{marginBottom: 8}}>{detail.description}</Paragraph>
                                ) : null}
                                <Descriptions column={2} size="small">
                                    <Descriptions.Item label="编码"><Text copyable>{detail.code}</Text></Descriptions.Item>
                                    <Descriptions.Item label="状态"><StatusTag status={detail.status}/></Descriptions.Item>
                                    <Descriptions.Item label="发布时间">{detail.publishTime || '—'}</Descriptions.Item>
                                    <Descriptions.Item label="工具数">{tools.length}</Descriptions.Item>
                                </Descriptions>
                            </Card>

                            <Card size="small" title="工具清单">
                                {tools.length === 0 ? (
                                    <Empty description="该服务没有已发布工具" style={{padding: 12}}/>
                                ) : (
                                    <Table
                                        size="small"
                                        rowKey="name"
                                        pagination={false}
                                        dataSource={tools}
                                        columns={[
                                            {title: '工具', dataIndex: 'name', width: 220},
                                            {
                                                title: '说明', dataIndex: 'description', ellipsis: true,
                                                render: (text) => text || '—',
                                            },
                                            {
                                                title: '', width: 90,
                                                render: (_, tool) => (
                                                    <Button
                                                        size="small"
                                                        type={tryTool?.name === tool.name ? 'primary' : 'default'}
                                                        icon={<PlayCircleOutlined/>}
                                                        onClick={() => openTry(tool)}
                                                    >
                                                        试调
                                                    </Button>
                                                ),
                                            },
                                        ]}
                                    />
                                )}
                            </Card>

                            {tryTool ? (
                                <Card size="small" title={`在线试调 · ${tryTool.name}`}>
                                    {tryTool.description ? (
                                        <Paragraph type="secondary" style={{marginTop: 0}}>{tryTool.description}</Paragraph>
                                    ) : null}
                                    <Space direction="vertical" size="small" style={{width: '100%'}}>
                                        <Select
                                            style={{width: 320, maxWidth: '100%'}}
                                            placeholder="选择 AK"
                                            value={tryAkId}
                                            onChange={setTryAkId}
                                            options={aks.map((ak) => ({
                                                value: ak.akId,
                                                label: `${ak.akName}（${ak.akMasked}）`,
                                            }))}
                                            notFoundContent="还没有可用 AK，请先在连接管理页签签发"
                                        />
                                        {params.length === 0 ? (
                                            <Paragraph type="secondary" style={{margin: 0}}>该工具未声明入参。</Paragraph>
                                        ) : (
                                            params.map((row) => (
                                                <div key={row.name}>
                                                    <Space size={4}>
                                                        <Text code>{row.name}</Text>
                                                        <Tag>{row.type}</Tag>
                                                        {row.required ? <Tag color="red">必填</Tag> : null}
                                                    </Space>
                                                    {row.description ? (
                                                        <div><Text type="secondary" style={{fontSize: 12}}>{row.description}</Text></div>
                                                    ) : null}
                                                    {row.type === 'object' || row.type === 'array' ? (
                                                        <Input.TextArea
                                                            rows={3}
                                                            spellCheck={false}
                                                            placeholder={row.type === 'array' ? '[1, 2]' : '{"key": "value"}'}
                                                            value={tryValues[row.name] ?? ''}
                                                            onChange={(event) =>
                                                                setTryValues((prev) => ({...prev, [row.name]: event.target.value}))}
                                                        />
                                                    ) : (
                                                        <Input
                                                            placeholder={row.type === 'boolean' ? 'true / false' : undefined}
                                                            value={tryValues[row.name] ?? ''}
                                                            onChange={(event) =>
                                                                setTryValues((prev) => ({...prev, [row.name]: event.target.value}))}
                                                        />
                                                    )}
                                                </div>
                                            ))
                                        )}
                                        {tryError ? <Paragraph type="danger" style={{margin: 0}}>{tryError}</Paragraph> : null}
                                        <Space>
                                            <Button type="primary" loading={running} onClick={() => run()}>发起试调</Button>
                                            <Text type="secondary" style={{fontSize: 12}}>
                                                用本人 AK 真实调用一次，AK 明文不出服务端
                                            </Text>
                                        </Space>
                                        {result ? (
                                            <Card size="small" type="inner" title={
                                                <Space size={4}>
                                                    <Tag color={tryTag.color}>{tryTag.label}</Tag>
                                                    {result.truncated ? <Tag>响应已截断</Tag> : null}
                                                </Space>
                                            }>
                                                {result.message ? (
                                                    <Paragraph type="danger" style={{marginTop: 0}}>{result.message}</Paragraph>
                                                ) : null}
                                                {result.body ? (
                                                    <pre style={{
                                                        margin: 0, maxHeight: 360, overflow: 'auto',
                                                        background: '#f6f6f6', padding: 8, borderRadius: 4, fontSize: 12,
                                                    }}>{prettyBody(result.body)}</pre>
                                                ) : null}
                                            </Card>
                                        ) : null}
                                    </Space>
                                </Card>
                            ) : null}
                        </Space>
                    )}
                </div>
            </Splitter.Panel>
        </Splitter>
    )
}

/** 连接管理：全部服务（含草稿/停用）与发布/启停操作 + 本人 AK 清单。 */
function ManageTab() {
    const {message} = App.useApp()
    const [services, setServices] = useState([])
    const [loading, setLoading] = useState(true)
    const [aks, setAks] = useState([])
    const [keyword, setKeyword] = useState('')

    const load = useCallback(async () => {
        setLoading(true)
        try {
            const page = await listServices({keyword: keyword.trim() || undefined})
            setServices(page?.records ?? [])
        } catch (error) {
            message.error(error instanceof Error ? error.message : '服务清单加载失败')
        } finally {
            setLoading(false)
        }
    }, [keyword, message])

    const loadAks = useCallback(async () => {
        try {
            setAks(await listAks())
        } catch (error) {
            message.error(error instanceof Error ? error.message : 'AK 清单加载失败')
        }
    }, [message])

    useEffect(() => {
        load()
        loadAks()
    }, [load, loadAks])

    const act = async (label, action, code) => {
        try {
            await action(code)
            message.success(`${label}成功`)
            await load()
        } catch (error) {
            message.error(error instanceof Error ? error.message : `${label}失败`)
        }
    }

    return (
        <Space direction="vertical" size="middle" style={{width: '100%'}}>
            <Card size="small" title="服务管理" extra={
                <Input.Search
                    placeholder="搜索名称 / 编码"
                    allowClear
                    style={{width: 240}}
                    onSearch={(value) => setKeyword(value)}
                />
            }>
                <Table
                    size="small"
                    rowKey="code"
                    loading={loading}
                    pagination={{pageSize: 10, showTotal: (total) => `共 ${total} 个服务`, showSizeChanger: true }}
                    dataSource={services}
                    columns={[
                        {title: '服务', dataIndex: 'name', width: 180},
                        {title: '编码', dataIndex: 'code', width: 180},
                        {title: '状态', dataIndex: 'status', width: 90, render: (status) => <StatusTag status={status}/>},
                        {title: '鉴权', dataIndex: 'authType', width: 100, render: (v) => v || 'NONE'},
                        {title: '上游地址', dataIndex: 'baseUrl', ellipsis: true, render: (v) => v || '—'},
                        {title: '工具数', dataIndex: 'toolCount', width: 80},
                        {
                            title: '未发布变更', dataIndex: 'hasUnpublishedChanges', width: 100,
                            render: (v) => (v ? <Tag color="orange">有</Tag> : <Tag>无</Tag>),
                        },
                        {title: '更新时间', dataIndex: 'updateTime', width: 170, render: (v) => v || '—'},
                        {
                            title: '操作', width: 200,
                            render: (_, record) => (
                                <Space size={4} wrap>
                                    {record.status !== 'PUBLISHED' ? (
                                        <Button size="small" type="link"
                                                onClick={() => act('发布', publishService, record.code)}>发布</Button>
                                    ) : null}
                                    {record.status === 'DISABLED' ? (
                                        <Button size="small" type="link"
                                                onClick={() => act('启用', enableService, record.code)}>启用</Button>
                                    ) : null}
                                    {record.status === 'PUBLISHED' ? (
                                        <Button size="small" type="link" danger
                                                onClick={() => act('停用', disableService, record.code)}>停用</Button>
                                    ) : null}
                                </Space>
                            ),
                        },
                    ]}
                />
            </Card>

            <Card size="small" title="本人 AK" extra={
                <Button size="small" icon={<ReloadOutlined/>} onClick={() => loadAks()}>刷新</Button>
            }>
                {aks.length === 0 ? (
                    <Empty description="还没有 AK；试调前需先在接入侧签发" style={{padding: 12}}/>
                ) : (
                    <List
                        size="small"
                        dataSource={aks}
                        renderItem={(ak) => (
                            <List.Item
                                actions={[
                                    <Tag key="state" color={ak.enable ? 'green' : 'red'}>
                                        {ak.enable ? '启用' : '停用'}
                                    </Tag>,
                                ]}
                            >
                                <List.Item.Meta
                                    title={<Space size={8}><Text strong>{ak.akName}</Text><Text code>{ak.akMasked}</Text></Space>}
                                    description={
                                        <Text type="secondary" style={{fontSize: 12}}>
                                            {ak.ownerType === 'personal' ? '个人' : ak.ownerType}
                                            {ak.description ? ` · ${ak.description}` : ''}
                                            {ak.createTime ? ` · ${ak.createTime}` : ''}
                                        </Text>
                                    }
                                />
                            </List.Item>
                        )}
                    />
                )}
            </Card>
        </Space>
    )
}

/** 连接页：连接市场（清单 + 详情 + 在线试调）与连接管理两个页签。 */
export default function ConnectionsPage() {
    return (
        <Tabs
            defaultActiveKey="market"
            items={[
                {key: 'market', label: '连接市场', children: <MarketTab/>},
                {key: 'manage', label: '连接管理', children: <ManageTab/>},
            ]}
        />
    )
}
