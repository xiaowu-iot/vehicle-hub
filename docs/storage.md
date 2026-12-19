# 文件存储

[English](en/storage.md)

主动安全报警附件、808 多媒体（照片、录音、录像）、809 车辆拍照、远程升级包都通过 `FileStore` 保存。有两种实现：

| 类型 | 说明 | 适合 |
|---|---|---|
| `local`（默认） | 本地目录，默认 `{vh.data-dir}/files` | 单机部署 |
| `s3` | S3 兼容的对象存储：AWS S3、MinIO、阿里云 OSS、腾讯云 COS，以及华为云 OBS 等其他 S3 兼容服务 | 文件多、要单独备份，或者接入和平台拆到不同机器（接入节点写文件、平台节点读文件） |

不配置时就是本地目录，行为和以前完全一样。

## 1. 配置项

都在 `vh.storage` 下，写在 `config/application.yml` 里（参考 [config/application.yml.example](../config/application.yml.example)，四家的写法都在里面注释着），也可以用环境变量（如 `VH_STORAGE_TYPE=s3`、`VH_STORAGE_S3_PROVIDER=aliyun`）。

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `vh.storage.type` | `local` | `local` 或 `s3` |
| `vh.storage.local-dir` | `{vh.data-dir}/files` | 本地目录，`local` 时用 |
| `vh.storage.min-free-space` | `1GB` | `local` 时，写入后磁盘剩余空间会低于它就拒绝写入（报警附件让终端稍后重传），防止附件、多媒体把磁盘写满。`0` 表示不检查 |
| `vh.storage.presign-ttl` | `10m` | 对象存储时浏览器下载地址（预签名地址）的有效期，最长 7 天 |
| `vh.storage.s3.provider` | `custom` | 服务商：`aws` / `minio` / `aliyun` / `tencent` / `custom`。按它补 endpoint 和访问风格的默认值（见下表） |
| `vh.storage.s3.region` | 按服务商 | 区域。`aliyun`、`tencent` 必填；`aws` 默认 `us-east-1`；`minio`、`custom` 一般不用填 |
| `vh.storage.s3.bucket` | — | 桶名，必填。桶要提前建好 |
| `vh.storage.s3.access-key` | 空 | 访问密钥 ID。不填时按 AWS 默认方式取（环境变量 `AWS_ACCESS_KEY_ID`、实例角色等） |
| `vh.storage.s3.secret-key` | 空 | 访问密钥 |
| `vh.storage.s3.endpoint` | 按服务商 | 服务地址。填了就以它为准，不填按服务商推（见下表）；`minio`、`custom` 要自己填 |
| `vh.storage.s3.public-endpoint` | 同 endpoint | 浏览器下载用的地址，生成预签名地址时用它。平台走内网或容器内地址访问存储时，填浏览器能打开的地址 |
| `vh.storage.s3.path-style` | 按服务商 | 路径风格访问（`endpoint/桶/对象`）还是虚拟主机风格（`桶.endpoint/对象`） |
| `vh.storage.s3.prefix` | 空 | 对象键的统一前缀，如 `vehicle-hub`。多个系统共用一个桶时用来区分 |

各服务商的默认值：

| `provider` | endpoint 不填时 | region | 访问风格 | 签名 |
|---|---|---|---|---|
| `aws` | SDK 按 region 推（`s3.{region}.amazonaws.com`） | 默认 `us-east-1` | 虚拟主机风格 | AWS 签名 V4 |
| `minio` | 必填，如 `http://127.0.0.1:9000` | 不用填 | 路径风格 | AWS 签名 V4 |
| `aliyun` | `https://oss-{region}.aliyuncs.com` | 必填，如 `cn-shenzhen`（写成控制台上的 `oss-cn-shenzhen` 也认） | 虚拟主机风格（OSS 只支持这种） | AWS 签名 V4（OSS 的 S3 兼容接口） |
| `tencent` | `https://cos.{region}.myqcloud.com` | 必填，如 `ap-guangzhou` | 虚拟主机风格（COS 只支持这种） | AWS 签名 V4（COS 的 S3 兼容接口） |
| `custom` | 必填 | 默认 `us-east-1` | 虚拟主机风格 | AWS 签名 V4 |

上传请求和预签名下载地址都用 AWS 签名 V4，地址里带 `X-Amz-Signature` 等参数，四家都支持。`endpoint`、`path-style` 写了就以写的为准，服务商只是给默认值。

密钥不要提交到代码仓库：放在服务器上的 `config/application.yml` 里，或者用环境变量 `VH_STORAGE_S3_ACCESS_KEY`、`VH_STORAGE_S3_SECRET_KEY` 传。给平台用的密钥只授予这个桶（或这个前缀）的读写删权限就够了。

## 2. 各家的写法

下面的密钥、桶名都是占位符，换成自己的。

### AWS S3

```yaml
vh:
  storage:
    type: s3
    s3:
      provider: aws
      region: ap-east-1
      bucket: <桶名>
      access-key: <访问密钥 ID>
      secret-key: <访问密钥>
```

### MinIO

自建；Docker 的 `storage` 档位起的就是它。

```yaml
vh:
  storage:
    type: s3
    s3:
      provider: minio
      endpoint: http://127.0.0.1:9000
      bucket: vh-files
      access-key: <访问密钥 ID>
      secret-key: <访问密钥>
```

- MinIO 默认用路径风格。给 MinIO 配了域名和通配符证书、想用虚拟主机风格时，加 `path-style: false`。
- Docker 部署时，平台在容器里用 `http://minio:9000` 访问，浏览器访问不到这个地址，所以要配 `public-endpoint`。[docker/compose.yaml](../docker/compose.yaml) 里平台的环境变量已经写好了注释掉的一组，打开即可。
- 桶要先在 MinIO 控制台（`http://本机:9001`）建好。

### 阿里云 OSS

```yaml
vh:
  storage:
    type: s3
    s3:
      provider: aliyun
      region: cn-shenzhen
      bucket: <桶名>
      access-key: <AccessKey ID>
      secret-key: <AccessKey Secret>
```

- OSS 只支持虚拟主机风格，`path-style` 别开。
- 平台和桶在同一地域时，可以走内网上传，不占公网流量：把 `endpoint` 填成 `https://oss-cn-shenzhen-internal.aliyuncs.com`，同时把 `public-endpoint` 填成 `https://oss-cn-shenzhen.aliyuncs.com`，否则浏览器拿到的下载地址打不开。
- 子账号（RAM 用户）的 AccessKey 只授权这个桶就行。

### 腾讯云 COS

```yaml
vh:
  storage:
    type: s3
    s3:
      provider: tencent
      region: ap-guangzhou
      bucket: <桶名-APPID>
      access-key: <SecretId>
      secret-key: <SecretKey>
```

- 桶名要带 APPID，就是控制台上显示的完整桶名，如 `vh-files-1250000000`。
- COS 只支持虚拟主机风格，`path-style` 别开。
- 用子账号（CAM 用户）的 SecretId / SecretKey，只授权这个桶就行。

### 其他 S3 兼容服务

华为云 OBS、Ceph、七牛等用 `custom`，endpoint、region、`path-style` 按服务商文档填：

```yaml
vh:
  storage:
    type: s3
    s3:
      provider: custom
      endpoint: https://obs.cn-south-1.myhuaweicloud.com
      region: cn-south-1
      bucket: <桶名>
      access-key: <访问密钥 ID>
      secret-key: <访问密钥>
```

云服务的 endpoint 都用 `https://`。

## 3. 文件放在哪

对象键 = 前缀 + 文件键，文件键和本地存储一样是 `分类/yyyyMMdd/随机名.扩展名`，例如前缀 `vehicle-hub` 时：

```
vehicle-hub/attachment/20261213/5f0c…e1.jpg   主动安全报警附件
vehicle-hub/media/20261213/…                  808 多媒体
vehicle-hub/jt809/20261213/…                  809 车辆拍照
vehicle-hub/firmware/20261213/…               远程升级包
```

库里只存文件键，不存前缀和桶名，所以换桶、改前缀只要把对象搬过去。从本地存储换成对象存储时，把 `{vh.data-dir}/files` 下的目录原样上传到「桶/前缀/」下（例如 `mc mirror data/files minio/vh-files/vehicle-hub`），老附件就能继续打开。

### 到期清理

报警附件和 808 多媒体按保留天数自动清理：每天 03:50 删除发生时间早于保留期的文件和对应记录，本地目录和对象存储都一样。存储暂时访问不了时，删不掉的记录留着，第二天再试。

| 配置项 | 默认值 | 说明 |
|---|---|---|
| `vh.platform.retention.attachment-days` | `365` | 主动安全报警附件（照片、视频片段）保留天数，`0` 表示不清理 |
| `vh.platform.retention.media-days` | `365` | 808 多媒体（拍照、录音、录像）保留天数，`0` 表示不清理 |

车多时附件是硬盘占用的大头：按每条报警约 2 MB（3 张照片 + 1 段视频）估算，1 万台车每天每车 5 条带附件的报警，一天就是约 100 GB。按硬盘或桶的容量把保留天数调小（如 30~90 天）。报警记录本身按 `vh.platform.alarm.retention-days` 单独保留。

## 4. 下载怎么走

- 页面看附件、照片、视频时先调 `GET /api/v1/attachments/{id}/link`（多媒体是 `/media-files/{id}/link`）取直连地址：
  - 对象存储时返回预签名地址，浏览器直接从存储下载，不经过平台，也不用给桶配跨域（CORS）。
  - 本地存储时 `url` 为空，页面改为带令牌调 `/content`，由平台代理输出。
- `/content` 接口保持不变：对象存储时 302 重定向到预签名地址，本地存储时直接输出文件。对接方脚本不用改。
- 权限校验都在平台这一步做，桶本身保持私有，不要开公共读。
- 附件名由终端上报，不可信：只有图片、音视频按原类型打开，其他类型（HTML、SVG 等）在预签名地址里也强制按附件下载。

## 5. 排查

- 启动日志里有「文件存储：对象存储 aliyun（https://oss-cn-shenzhen.aliyuncs.com，虚拟主机风格），桶 …」这样一行说明连上了，同时能看出 endpoint 和访问风格推得对不对。如果是「现在访问不了」的警告，检查 endpoint、密钥、桶名和访问风格。平台照常启动，桶能访问后自动恢复。
- 启动报「要填 vh.storage.s3.region」「要填 vh.storage.s3.endpoint」：按提示补上对应服务商的必填项。
- 上传报签名错误：多半是 `region` 和桶所在地域不一致，或者访问风格和服务商要求的不一致。
- 页面图片打不开、直接访问预签名地址报过期：服务器时间不准（预签名按服务器时间计算有效期），校一下时间。
