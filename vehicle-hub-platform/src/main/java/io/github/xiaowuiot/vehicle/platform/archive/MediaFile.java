package io.github.xiaowuiot.vehicle.platform.archive;

import io.github.xiaowuiot.vehicle.core.persistence.BaseEntity;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * 0x0801 多媒体（拍照、录音、录像）。文件本身在 FileStore，这里只存索引。
 */
@Getter
@Setter
@Entity
@Table(name = "vh_media_file")
public class MediaFile extends BaseEntity {

    private String terminalId;
    private Long vehicleId;
    private Long orgId;
    private long mediaId;
    /** 0 图像 1 音频 2 视频 */
    private int mediaType;
    /** 0 JPEG 1 TIF 2 MP3 3 WAV 4 WMV */
    private int format;
    private int eventCode;
    private int channel;
    private String fileKey;
    private Double lng;
    private Double lat;
    private Instant occurredAt;
}
