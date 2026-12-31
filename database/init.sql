-- MySQL 8.4+. Run once with an empty application database selected.
-- DATETIME(6) values are UTC. Calendar dates use Asia/Shanghai.

CREATE TABLE app_users (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '账号 ID，自增主键',
    username VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '用户名：3-64 位小写字母/数字/点/下划线/连字符',
    password_hash VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'BCrypt 密码哈希（60 字符），永不存明文',
    role VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '角色：ADMIN=管理员（可导入/管用户） / VIEWER=只读查看',
    enabled BOOLEAN NOT NULL DEFAULT TRUE COMMENT '是否启用：禁用后无法登录且现有会话立即失效',
    session_version BIGINT NOT NULL DEFAULT 0 COMMENT '会话版本号：改密码/角色/启用状态时递增，使旧会话全部失效',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '账号创建时间（UTC）',
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6) COMMENT '账号最近更新时间（UTC）',
    PRIMARY KEY (id),
    CONSTRAINT uk_app_users_username UNIQUE (username),
    CONSTRAINT ck_app_user_role CHECK (role IN ('ADMIN', 'VIEWER')),
    CONSTRAINT ck_app_user_session_version CHECK (session_version >= 0)
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT '登录账号：密码只存 BCrypt 哈希，无公开注册，管理员创建';

CREATE TABLE app_user_lock (
    id TINYINT NOT NULL COMMENT '固定值 1，仅一行',
    PRIMARY KEY (id),
    CONSTRAINT ck_single_app_user_lock CHECK (id = 1)
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT '账号变更串行锁：固定单行，账号管理事务在此排队，保护最后一个启用管理员';

CREATE TABLE health_samples (
    sample_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '样本唯一键：来源+指标+测量时间等信息的 SHA-256，保证重复导入幂等',
    source_sample_id VARCHAR(200) NULL COMMENT '来源系统内的原始样本 ID（如有）',
    metric VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '指标标识：bodyWeight=体重(kg) / bodyFatPercentage=体脂率(%)',
    normalized_value DECIMAL(16, 6) NOT NULL COMMENT '归一化后的数值：体重 kg、体脂率百分数（0-100）',
    measured_at DATETIME(6) NOT NULL COMMENT '测量时间（UTC 存储，展示按上海时区）',
    source VARCHAR(200) NOT NULL COMMENT '数据来源名称：米家 / Keep / Zepp Life / 健康 等',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '行创建时间（UTC）',
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6) COMMENT '行最近更新时间（UTC）',
    user_id BIGINT NOT NULL DEFAULT 0 COMMENT '归属账号 ID（app_users.id）',
    PRIMARY KEY (user_id, sample_key),
    CONSTRAINT ck_health_sample_metric CHECK (metric IN ('bodyWeight', 'bodyFatPercentage')),
    CONSTRAINT ck_health_sample_value CHECK (
        (metric = 'bodyWeight' AND normalized_value > 0 AND normalized_value <= 1000)
        OR (metric = 'bodyFatPercentage' AND normalized_value >= 0 AND normalized_value <= 100)
    )
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT '身体成分样本：导入 Apple 健康数据时镜像出的体重/体脂日度测量值';

CREATE INDEX idx_health_samples_measured_at ON health_samples (measured_at);
CREATE INDEX idx_health_samples_user_measured_at ON health_samples (user_id, measured_at);

CREATE TABLE legacy_daily_measurements (
    measurement_date DATE NOT NULL COMMENT '测量日期（上海自然日）',
    body_weight DECIMAL(16, 6) NOT NULL COMMENT '体重（kg）',
    body_fat_percentage DECIMAL(16, 6) NULL COMMENT '体脂率（%），可能缺失',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '行创建时间（UTC）',
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6) COMMENT '行最近更新时间（UTC）',
    user_id BIGINT NOT NULL DEFAULT 0 COMMENT '归属账号 ID（app_users.id）',
    PRIMARY KEY (user_id, measurement_date),
    CONSTRAINT ck_legacy_weight CHECK (body_weight > 0 AND body_weight <= 1000),
    CONSTRAINT ck_legacy_body_fat CHECK (
        body_fat_percentage IS NULL OR (body_fat_percentage >= 0 AND body_fat_percentage <= 100)
    )
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT '历史遗留的每日身体测量记录（旧导入脚本产物，仅作追溯）';

CREATE TABLE health_ingestion_lock (
    id TINYINT NOT NULL COMMENT '固定值 1，仅一行',
    PRIMARY KEY (id),
    CONSTRAINT ck_single_health_ingestion_lock CHECK (id = 1)
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT '样本写入串行锁：固定单行，写入事务在此排队';

CREATE TABLE apple_import_runs (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '导入任务 ID，自增主键',
    user_id BIGINT NOT NULL COMMENT '发起导入的账号 ID（app_users.id）',
    file_name VARCHAR(300) NOT NULL COMMENT '上传的 zip 文件名（如 apple_health_export.zip）',
    file_size_bytes BIGINT NOT NULL COMMENT '上传文件大小（字节，可达 1GB+）',
    export_date DATETIME(6) NULL COMMENT '导出包内 ExportDate 声明的导出时刻（UTC）',
    status VARCHAR(16) NOT NULL COMMENT '任务状态：RUNNING=后台解析中 / SUCCEEDED=成功 / FAILED=失败（含原因）',
    error_message VARCHAR(1000) NULL COMMENT '失败时的错误摘要（截断到 1000 字符）',
    counts_json TEXT NULL COMMENT '进度与结果计数 JSON：recordsParsed 已解析条数、recordsAffected 落库条数、workoutsParsed 运动次数等',
    me_info_json TEXT NULL COMMENT '导出包 Me 元数据 JSON：出生日期、生物性别、血型等档案信息',
    started_at DATETIME(6) NOT NULL COMMENT '任务开始时间（UTC）',
    finished_at DATETIME(6) NULL COMMENT '任务结束时间（UTC），运行中为空',
    PRIMARY KEY (id),
    CONSTRAINT ck_apple_import_status CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED'))
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT 'Apple 健康导出包导入任务：每次上传一行，前端轮询其状态展示进度';

CREATE INDEX idx_apple_import_runs_user ON apple_import_runs (user_id, started_at);

CREATE TABLE apple_health_records (
    user_id BIGINT NOT NULL COMMENT '归属账号 ID（app_users.id）',
    record_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '记录唯一键：类型+来源+设备+起止时间+值的 SHA-256，重复导入幂等更新',
    type VARCHAR(150) NOT NULL COMMENT 'HealthKit 类型标识，如 HKQuantityTypeIdentifierHeartRate / HKCategoryTypeIdentifierSleepAnalysis',
    kind VARCHAR(10) NOT NULL COMMENT '记录类别：quantity=数值型 / category=分类型（睡眠分期等）',
    num_value DECIMAL(20, 6) NULL COMMENT '数值型记录的数值：按导出原始单位（体脂率为 0-1 比率、心率 BPM、能耗 kcal 等）',
    raw_value VARCHAR(200) NOT NULL COMMENT '原始值字符串（分类型记录存枚举值，如 HKCategoryValueSleepAnalysisAsleepDeep）',
    unit VARCHAR(64) NULL COMMENT '导出声明的单位：kcal / count/min / percent 等',
    source_name VARCHAR(200) NOT NULL COMMENT '来源 App 名称：Apple Watch / Keep / 米家 / Zepp Life 等',
    device VARCHAR(300) NULL COMMENT '采集设备描述（watch/iphone 型号等）',
    start_at DATETIME(6) NOT NULL COMMENT '记录开始时间（UTC 存储，按上海时区聚合展示）',
    end_at DATETIME(6) NULL COMMENT '记录结束时间（UTC）：区间型记录（睡眠段）必填，瞬时记录为空',
    creation_at DATETIME(6) NULL COMMENT 'HealthKit 创建时间（UTC）',
    PRIMARY KEY (user_id, record_key),
    CONSTRAINT ck_apple_record_kind CHECK (kind IN ('quantity', 'category'))
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT 'Apple 健康全量记录：导出.xml 中每条 Record（心率/步数/能耗/睡眠/体成分等）一行';

CREATE INDEX idx_apple_records_source ON apple_health_records (user_id, source_name);
CREATE INDEX idx_apple_records_user_type_time_value
    ON apple_health_records (user_id, type, start_at, num_value);

CREATE TABLE apple_workouts (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '运动 ID，自增主键',
    user_id BIGINT NOT NULL COMMENT '归属账号 ID（app_users.id）',
    workout_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '运动唯一键：类型+来源+起止时间的 SHA-256，重复导入幂等',
    activity_type VARCHAR(150) NOT NULL COMMENT '运动类型：HKWorkoutActivityTypeRunning / Walking / TraditionalStrengthTraining 等',
    duration_sec DECIMAL(14, 4) NULL COMMENT '运动时长（秒）',
    total_distance_km DECIMAL(14, 6) NULL COMMENT '总距离（km）：跑步/骑行/步行等，力量训练为空',
    total_energy_kcal DECIMAL(14, 6) NULL COMMENT 'Workout 属性上的总能量（kcal），HK17 导出常为空，实际值见 active_energy_kcal',
    source_name VARCHAR(200) NOT NULL COMMENT '记录来源 App：Apple Watch / Keep 等',
    device VARCHAR(300) NULL COMMENT '采集设备描述',
    start_at DATETIME(6) NOT NULL COMMENT '运动开始时间（UTC）',
    end_at DATETIME(6) NULL COMMENT '运动结束时间（UTC）',
    creation_at DATETIME(6) NULL COMMENT 'HealthKit 创建时间（UTC）',
    statistics_json TEXT NULL COMMENT 'WorkoutStatistics 原始数组 JSON：能耗/心率/步数/心率分区等统计的完整保留',
    events_json TEXT NULL COMMENT 'WorkoutEvent 原始数组 JSON：暂停/恢复等事件序列',
    metadata_json TEXT NULL COMMENT '运动元数据 JSON：室内外标识、时区、天气、平均 METs 等',
    route_file VARCHAR(300) NULL COMMENT 'GPS 轨迹文件相对路径（workout-routes/route_x.gpx），无轨迹为空',
    active_energy_kcal DECIMAL(14, 4) NULL COMMENT '活动能量（kcal）：从 WorkoutStatistics 的 ActiveEnergyBurned 求和预解析，供能拆分用',
    basal_energy_kcal DECIMAL(14, 4) NULL COMMENT '运动期间基础能量（kcal）：从 WorkoutStatistics 的 BasalEnergyBurned 预解析',
    avg_heart_rate DECIMAL(10, 2) NULL COMMENT '平均心率（BPM）：从 WorkoutStatistics 的 HeartRate average 预解析',
    avg_mets DECIMAL(10, 4) NULL COMMENT '平均强度 METs：来自运动元数据 HKAverageMETs，无心率时用于估算供能强度',
    PRIMARY KEY (id),
    CONSTRAINT uk_apple_workouts_user_key UNIQUE (user_id, workout_key)
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT '运动记录：导出.xml 中每个 Workout 元素，能耗/心率等统计已预解析成列';

CREATE INDEX idx_apple_workouts_user_start ON apple_workouts (user_id, start_at);
CREATE INDEX idx_apple_workouts_user_energy
    ON apple_workouts (user_id, start_at, active_energy_kcal);

CREATE TABLE apple_workout_route_points (
    id BIGINT NOT NULL AUTO_INCREMENT COMMENT '轨迹点 ID，自增主键',
    user_id BIGINT NOT NULL COMMENT '归属账号 ID（app_users.id）',
    workout_id BIGINT NOT NULL COMMENT '所属运动 ID（apple_workouts.id）',
    point_time DATETIME(6) NOT NULL COMMENT '轨迹点时间（UTC）',
    lon DECIMAL(11, 8) NOT NULL COMMENT '经度（WGS-84）',
    lat DECIMAL(10, 8) NOT NULL COMMENT '纬度（WGS-84）',
    elevation_m DECIMAL(9, 3) NULL COMMENT '海拔（米）',
    speed_mps DECIMAL(10, 4) NULL COMMENT '瞬时速度（米/秒）',
    course_deg DECIMAL(8, 4) NULL COMMENT '航向角（度）',
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT '运动 GPS 轨迹点：导入时解析 workout-routes 下的 GPX 文件逐点入库';

CREATE INDEX idx_apple_route_points_workout ON apple_workout_route_points (workout_id, point_time);

CREATE TABLE apple_activity_summaries (
    user_id BIGINT NOT NULL COMMENT '归属账号 ID（app_users.id）',
    summary_date DATE NOT NULL COMMENT '汇总日期（上海自然日）',
    active_energy_kcal DECIMAL(12, 3) NULL COMMENT '活动消耗（kcal）：红色移动圆环实际值',
    active_energy_goal_kcal DECIMAL(12, 3) NULL COMMENT '活动消耗目标（kcal/日）',
    apple_move_time_min DECIMAL(12, 3) NULL COMMENT '移动时长（分钟）',
    apple_move_time_goal_min DECIMAL(12, 3) NULL COMMENT '移动时长目标（分钟/日）',
    apple_exercise_time_min DECIMAL(12, 3) NULL COMMENT '锻炼时长（分钟）：绿色锻炼圆环实际值',
    apple_exercise_time_goal_min DECIMAL(12, 3) NULL COMMENT '锻炼时长目标（分钟/日）',
    apple_stand_hours DECIMAL(8, 2) NULL COMMENT '站立小时数：蓝色站立圆环实际值',
    apple_stand_hours_goal DECIMAL(8, 2) NULL COMMENT '站立小时目标（小时/日）',
    PRIMARY KEY (user_id, summary_date)
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT 'Apple Watch 活动圆环日汇总：导出.xml 中每个 ActivitySummary（移动/锻炼/站立）';

CREATE TABLE apple_dataset_summary (
    user_id BIGINT NOT NULL COMMENT '归属账号 ID（app_users.id），主键',
    record_count BIGINT NOT NULL COMMENT '健康记录总条数（apple_health_records）',
    earliest_at DATETIME(6) NULL COMMENT '全部记录中最早的时间（UTC）',
    latest_at DATETIME(6) NULL COMMENT '全部记录中最晚的时间（UTC）',
    workout_count BIGINT NOT NULL COMMENT '运动记录总条数（apple_workouts）',
    refreshed_at DATETIME(6) NOT NULL COMMENT '本行结算时间（UTC）：晚于最近一次成功导入则视为新鲜',
    PRIMARY KEY (user_id)
) ENGINE = InnoDB DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin
    COMMENT '数据集摘要物化表：导入完成后结算一次，仪表盘直读避免百万行实时聚合';

-- Account and ingestion transactions lock these rows with SELECT ... FOR UPDATE.
-- The application creates the first administrator from its startup configuration.
INSERT INTO app_user_lock (id) VALUES (1);
INSERT INTO health_ingestion_lock (id) VALUES (1);
