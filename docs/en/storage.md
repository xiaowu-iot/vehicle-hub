# File Storage

[中文](../storage.md)

Active-safety alarm attachments, JT/T 808 multimedia (photos, audio, video), JT/T 809 vehicle photos and remote-upgrade packages are all saved through `FileStore`. There are two implementations:

| Type | Description | Good for |
|---|---|---|
| `local` (default) | A local directory, `{vh.data-dir}/files` by default | Single-node deployments |
| `s3` | S3-compatible object storage: AWS S3, MinIO, Alibaba Cloud OSS, Tencent Cloud COS, plus other S3-compatible services such as Huawei Cloud OBS | Many files, separate backups, or access and platform roles on different machines (access nodes write files, platform nodes read them) |

Without any configuration the local directory is used, exactly as before.

## 1. Settings

All settings live under `vh.storage` in `config/application.yml` (see [config/application.yml.example](../../config/application.yml.example), which has all four providers commented out). Environment variables work too, e.g. `VH_STORAGE_TYPE=s3`, `VH_STORAGE_S3_PROVIDER=aliyun`.

| Setting | Default | Description |
|---|---|---|
| `vh.storage.type` | `local` | `local` or `s3` |
| `vh.storage.local-dir` | `{vh.data-dir}/files` | Local directory, used with `local` |
| `vh.storage.min-free-space` | `1GB` | With `local`, refuse a write that would leave less free disk space than this (alarm attachments are retried by the terminal later), so attachments and multimedia cannot fill the disk. `0` disables the check |
| `vh.storage.presign-ttl` | `10m` | With object storage, how long the browser download URL (presigned URL) stays valid; at most 7 days |
| `vh.storage.s3.provider` | `custom` | Provider: `aws` / `minio` / `aliyun` / `tencent` / `custom`. Supplies defaults for the endpoint and addressing style (see the next table) |
| `vh.storage.s3.region` | per provider | Region. Required for `aliyun` and `tencent`; `aws` defaults to `us-east-1`; usually not needed for `minio` and `custom` |
| `vh.storage.s3.bucket` | — | Bucket name, required. Create the bucket beforehand |
| `vh.storage.s3.access-key` | empty | Access key ID. When empty, the AWS default chain is used (`AWS_ACCESS_KEY_ID` environment variable, instance role and so on) |
| `vh.storage.s3.secret-key` | empty | Secret access key |
| `vh.storage.s3.endpoint` | per provider | Service URL. If set it always wins; otherwise it is derived from the provider (see below). Required for `minio` and `custom` |
| `vh.storage.s3.public-endpoint` | same as endpoint | URL browsers use to download; presigned URLs are built from it. Set it when the platform reaches the storage through an internal or container address |
| `vh.storage.s3.path-style` | per provider | Path-style (`endpoint/bucket/object`) or virtual-hosted style (`bucket.endpoint/object`) |
| `vh.storage.s3.prefix` | empty | Common prefix for object keys, e.g. `vehicle-hub`. Useful when several systems share one bucket |

Provider defaults:

| `provider` | Endpoint when not set | Region | Addressing | Signing |
|---|---|---|---|---|
| `aws` | Derived by the SDK from the region (`s3.{region}.amazonaws.com`) | Defaults to `us-east-1` | Virtual-hosted | AWS Signature V4 |
| `minio` | Required, e.g. `http://127.0.0.1:9000` | Not needed | Path-style | AWS Signature V4 |
| `aliyun` | `https://oss-{region}.aliyuncs.com` | Required, e.g. `cn-shenzhen` (the console form `oss-cn-shenzhen` is accepted too) | Virtual-hosted (the only style OSS supports) | AWS Signature V4 (OSS S3-compatible API) |
| `tencent` | `https://cos.{region}.myqcloud.com` | Required, e.g. `ap-guangzhou` | Virtual-hosted (the only style COS supports) | AWS Signature V4 (COS S3-compatible API) |
| `custom` | Required | Defaults to `us-east-1` | Virtual-hosted | AWS Signature V4 |

Both uploads and presigned download URLs use AWS Signature V4; the URLs carry `X-Amz-Signature` and related parameters, which all four providers accept. If you set `endpoint` or `path-style` yourself, your value wins; the provider only supplies defaults.

Do not commit keys to a code repository: keep them in `config/application.yml` on the server, or pass them as `VH_STORAGE_S3_ACCESS_KEY` and `VH_STORAGE_S3_SECRET_KEY`. The key used by the platform only needs read, write and delete permission on this bucket (or this prefix).

## 2. Provider examples

Keys and bucket names below are placeholders; use your own.

### AWS S3

```yaml
vh:
  storage:
    type: s3
    s3:
      provider: aws
      region: ap-east-1
      bucket: <bucket>
      access-key: <access key id>
      secret-key: <secret key>
```

### MinIO

Self-hosted; it is what the Docker `storage` profile starts.

```yaml
vh:
  storage:
    type: s3
    s3:
      provider: minio
      endpoint: http://127.0.0.1:9000
      bucket: vh-files
      access-key: <access key id>
      secret-key: <secret key>
```

- MinIO uses path-style by default. If you gave MinIO a domain with a wildcard certificate and want virtual-hosted style, add `path-style: false`.
- In Docker the platform reaches MinIO as `http://minio:9000` inside the container network, which browsers cannot open, so set `public-endpoint`. [docker/compose.yaml](../../docker/compose.yaml) already has a commented-out set of environment variables for the platform; uncomment them.
- Create the bucket first in the MinIO console (`http://your-host:9001`).

### Alibaba Cloud OSS

```yaml
vh:
  storage:
    type: s3
    s3:
      provider: aliyun
      region: cn-shenzhen
      bucket: <bucket>
      access-key: <AccessKey ID>
      secret-key: <AccessKey Secret>
```

- OSS only supports virtual-hosted style; do not turn on `path-style`.
- When the platform and the bucket are in the same region you can upload over the internal network: set `endpoint` to `https://oss-cn-shenzhen-internal.aliyuncs.com` and `public-endpoint` to `https://oss-cn-shenzhen.aliyuncs.com`, otherwise the download URLs browsers receive will not open.
- An AccessKey of a RAM user with access to this bucket only is enough.

### Tencent Cloud COS

```yaml
vh:
  storage:
    type: s3
    s3:
      provider: tencent
      region: ap-guangzhou
      bucket: <bucket-APPID>
      access-key: <SecretId>
      secret-key: <SecretKey>
```

- The bucket name includes the APPID, i.e. the full name shown in the console, such as `vh-files-1250000000`.
- COS only supports virtual-hosted style; do not turn on `path-style`.
- Use the SecretId / SecretKey of a CAM sub-user with access to this bucket only.

### Other S3-compatible services

Use `custom` for Huawei Cloud OBS, Ceph, Qiniu and the like, and fill in the endpoint, region and `path-style` from the provider's documentation:

```yaml
vh:
  storage:
    type: s3
    s3:
      provider: custom
      endpoint: https://obs.cn-south-1.myhuaweicloud.com
      region: cn-south-1
      bucket: <bucket>
      access-key: <access key id>
      secret-key: <secret key>
```

Use `https://` endpoints for cloud services.

## 3. Where files go

Object key = prefix + file key. The file key is the same as with local storage, `category/yyyyMMdd/random-name.ext`. With prefix `vehicle-hub`:

```
vehicle-hub/attachment/20261213/5f0c…e1.jpg   active-safety alarm attachment
vehicle-hub/media/20261213/…                  JT/T 808 multimedia
vehicle-hub/jt809/20261213/…                  JT/T 809 vehicle photo
vehicle-hub/firmware/20261213/…               remote-upgrade package
```

The database stores only the file key, not the prefix or bucket, so changing the bucket or prefix only means moving the objects. When switching from local storage to object storage, upload the directories under `{vh.data-dir}/files` unchanged to `bucket/prefix/` (e.g. `mc mirror data/files minio/vh-files/vehicle-hub`) and old attachments keep working.

### Expiry

Alarm attachments and JT/T 808 multimedia are deleted automatically after their retention period: every day at 03:50 the platform deletes files older than the period, together with their records, for both local and object storage. If the storage is temporarily unreachable, records whose files could not be deleted are kept and retried the next day.

| Setting | Default | Description |
|---|---|---|
| `vh.platform.retention.attachment-days` | `365` | Days to keep active-safety alarm attachments (photos, video clips). `0` keeps them forever |
| `vh.platform.retention.media-days` | `365` | Days to keep JT/T 808 multimedia (photos, audio, video). `0` keeps them forever |

With many vehicles, attachments take most of the disk: at about 2 MB per alarm (3 photos + 1 video clip), 10,000 vehicles with 5 attachment alarms each per day add about 100 GB a day. Lower the retention (e.g. 30–90 days) to fit the disk or bucket. Alarm records themselves are kept separately, per `vh.platform.alarm.retention-days`.

## 4. How downloads work

- When a page shows an attachment, photo or video, it first calls `GET /api/v1/attachments/{id}/link` (`/media-files/{id}/link` for multimedia) to get a direct URL:
  - With object storage it returns a presigned URL. The browser downloads straight from the storage without going through the platform, and the bucket needs no CORS setup.
  - With local storage `url` is empty, and the page calls `/content` with its token instead; the platform streams the file.
- The `/content` endpoint is unchanged: with object storage it redirects (302) to the presigned URL, with local storage it streams the file. Integration scripts need no changes.
- Permission checks all happen in the platform; keep the bucket private and do not enable public read.
- Attachment names come from terminals and are not trusted: only images, audio and video open inline. Everything else (HTML, SVG, …) is forced to download, in presigned URLs too.

## 5. Troubleshooting

- A startup log line like "文件存储：对象存储 aliyun（https://oss-cn-shenzhen.aliyuncs.com，虚拟主机风格），桶 …" means the connection works, and also shows which endpoint and addressing style were derived. If you see the warning that the bucket cannot be reached, check the endpoint, keys, bucket name and addressing style. The platform still starts and recovers once the bucket is reachable.
- Startup fails asking for `vh.storage.s3.region` or `vh.storage.s3.endpoint`: fill in the setting that provider requires.
- Signature errors on upload: usually the `region` does not match the bucket's region, or the addressing style does not match what the provider expects.
- Images fail to load or a presigned URL reports it has expired right away: the server clock is off (presigned URLs are valid relative to server time); sync the time.
