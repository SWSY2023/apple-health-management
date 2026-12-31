import type { AppleInsightGroup } from '@/api/apple'

interface Metric {
  type: string
  label: string
  unit: string
  digits: number
  description: string
}

interface Group {
  label: string
  icon: string
  dailyLabel: string
  metrics: [Metric, ...Metric[]]
}

function metric(
  identifier: string,
  label: string,
  unit: string,
  digits: number,
  description: string,
): Metric {
  return { type: `HKQuantityTypeIdentifier${identifier}`, label, unit, digits, description }
}

export const insightGroups: Record<AppleInsightGroup, Group> = {
  heart: {
    label: '心肺与恢复',
    icon: 'heart-pulse',
    dailyLabel: '每日样本均值',
    metrics: [
      metric('RestingHeartRate', '静息心率', 'bpm', 1, '身体处于静息状态时的心跳频率。'),
      metric('HeartRateVariabilitySDNN', '心率变异性', 'ms', 1, '用 SDNN 表示相邻心跳间隔的变化。'),
      metric('VO2Max', '最大摄氧量', 'mL/kg/min', 1, '运动时每公斤体重每分钟可利用的最大氧量。'),
      metric(
        'HeartRateRecoveryOneMinute',
        '心率恢复（1 分钟）',
        'bpm',
        1,
        '从运动峰值心率到结束运动一分钟后的降幅。',
      ),
      metric('HeartRate', '心率', 'bpm', 1, '导入的心率样本，可能包含静息、活动和运动测量。'),
      metric('WalkingHeartRateAverage', '步行平均心率', 'bpm', 1, 'Apple 健康记录的步行平均心率。'),
      metric('RespiratoryRate', '呼吸频率', '次/分', 1, '每分钟呼吸的次数。'),
      metric(
        'AppleSleepingWristTemperature',
        '睡眠手腕绝对温度',
        '℃',
        2,
        '睡眠期间整夜汇总的绝对温度读数；Apple 健康中与基线比较的显示会不同。',
      ),
    ],
  },
  mobility: {
    label: '步态',
    icon: 'footsteps',
    dailyLabel: '每日样本均值',
    metrics: [
      metric('WalkingSpeed', '步行速度', 'km/h', 2, '在平地稳定行走时的速度。'),
      metric('WalkingStepLength', '步行步长', 'cm', 1, '在平地稳定行走时，每一步前进的距离。'),
      metric(
        'WalkingDoubleSupportPercentage',
        '双脚支撑时间',
        '%',
        1,
        '在平地稳定行走时，双脚同时触地的时间比例。',
      ),
      metric(
        'WalkingAsymmetryPercentage',
        '步行不对称性',
        '%',
        1,
        '在平地行走时，两只脚移动速度不同的步数比例。',
      ),
      metric(
        'AppleWalkingSteadiness',
        '步行稳定性',
        '%',
        1,
        'Apple 健康根据步行数据记录的稳定性估计。',
      ),
      metric(
        'SixMinuteWalkTestDistance',
        '六分钟步行距离',
        'm',
        1,
        'Apple 健康记录的六分钟平地步行距离，可能包含设备估计。',
      ),
      metric('StairAscentSpeed', '上楼速度', 'm/s', 2, '走上楼梯时的垂直速度。'),
      metric('StairDescentSpeed', '下楼速度', 'm/s', 2, '走下楼梯时的垂直速度。'),
    ],
  },
  running: {
    label: '跑步',
    icon: 'run',
    dailyLabel: '每日样本均值',
    metrics: [
      metric('RunningSpeed', '跑步速度', 'km/h', 2, 'Apple 健康记录的跑步速度。'),
      metric('RunningPower', '跑步功率', 'W', 1, '跑步时的功率输出估计。'),
      metric('RunningGroundContactTime', '触地时间', 'ms', 1, '跑步时每一步脚与地面接触的时间。'),
      metric('RunningStrideLength', '跑步步幅', 'm', 2, '跑步时每一步前进的距离。'),
      metric(
        'RunningVerticalOscillation',
        '垂直振幅',
        'cm',
        1,
        '跑步时骨盆随每一步上下移动的距离。',
      ),
    ],
  },
  hearing: {
    label: '听力',
    icon: 'activity',
    dailyLabel: '每日最高样本读数',
    metrics: [
      metric(
        'EnvironmentalAudioExposure',
        '环境声音',
        'dB(A)',
        1,
        '设备记录的环境声级。剂量同时取决于声级与暴露时间。',
      ),
      metric(
        'HeadphoneAudioExposure',
        '耳机音量',
        'dB(A)',
        1,
        '设备记录的耳机声级。剂量同时取决于声级与暴露时间。',
      ),
    ],
  },
}
