package com.posecoach.overlay

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

data class CoachAdvice(
    val metrics: String,
    val tip: String,
    val script: String
)

object PoseRuleEngine {

    private val presetTips = listOf(
        CoachAdvice("街拍 · 灵感", "尝试「左三分七分身」，往后退 1 步拉长比例", "对模特说：“脚一前一后站，重心放后脚，肩膀放松侧过来～”"),
        CoachAdvice("手部 · 引导", "打破对称：让一只手有自然落点", "对模特说：“一手轻插兜或搭腰际，另一手自然放松或拨一下头发。”"),
        CoachAdvice("靠墙 · 构图", "借柱子或墙面制造纵向线条与立体光影", "对模特说：“半边肩轻靠柱子，头微微歪向靠墙那边，浅笑一下。”"),
        CoachAdvice("动态 · 抓拍", "抓拍微动作比干站着自然十倍", "对模特说：“慢走两步，听到我喊停就回头看我！”"),
        CoachAdvice("暗调 · 情绪", "人物放右侧三分线，左侧留出呼吸感", "对模特说：“别笑，下巴微微抬高 5°，眼神冷一点直看镜头。”")
    )

    fun nextPreset(index: Int): CoachAdvice = presetTips[index % presetTips.size]

    fun analyze(landmarks: List<NormalizedLandmark>, fallbackIdx: Int): CoachAdvice {
        if (landmarks.size < 29) return nextPreset(fallbackIdx)

        val lEye = landmarks[2]
        val rEye = landmarks[5]
        val lSh = landmarks[11]
        val rSh = landmarks[12]
        val lEl = landmarks[13]
        val rEl = landmarks[14]
        val lWr = landmarks[15]
        val rWr = landmarks[16]
        val lHip = landmarks[23]
        val rHip = landmarks[24]
        val lAnk = landmarks[27]
        val rAnk = landmarks[28]

        val shoulderWidth = hypot((lSh.x() - rSh.x()).toDouble(), (lSh.y() - rSh.y()).toDouble()).toFloat()
        val torsoH = abs(((lHip.y() + rHip.y()) / 2f) - ((lSh.y() + rSh.y()) / 2f))
        val centerX = (lSh.x() + rSh.x()) / 2f
        val headTiltDeg = Math.toDegrees(atan2((lEye.y() - rEye.y()).toDouble(), (lEye.x() - rEye.x()).toDouble()))
        val shTiltDeg = Math.toDegrees(atan2((lSh.y() - rSh.y()).toDouble(), (lSh.x() - rSh.x()).toDouble()))

        val framing = when {
            torsoH > 0.34f -> "太近"
            lAnk.visibility().orElse(0f) > 0.5f && rAnk.visibility().orElse(0f) > 0.5f && lAnk.y() < 0.96f -> "全身"
            torsoH < 0.16f -> "偏远"
            else -> "七分身"
        }
        val pos = when {
            centerX < 0.42f -> "左三分"
            centerX > 0.58f -> "右三分"
            else -> "居中"
        }
        val metrics = "$framing · $pos"

        val lArmDx = abs(lWr.x() - lSh.x()) / (shoulderWidth + 1e-4f)
        val rArmDx = abs(rWr.x() - rSh.x()) / (shoulderWidth + 1e-4f)
        val armsStiff = (lWr.y() > lEl.y() && lEl.y() > lSh.y()) &&
            (rWr.y() > rEl.y() && rEl.y() > rSh.y()) &&
            lArmDx < 0.42f && rArmDx < 0.42f

        val bodyRatio = shoulderWidth / (torsoH + 1e-4f)
        val tooStraight = bodyRatio > 0.80f && abs(shTiltDeg) < 5.0

        return when {
            torsoH > 0.36f -> CoachAdvice(
                metrics,
                "站得偏近：退后约 1～1.5 米留出构图空间",
                "或者直接切到原相机 2x 长焦，人物脸型更立体显瘦"
            )
            armsStiff -> CoachAdvice(
                metrics,
                "双臂贴身略僵硬，给手找个自然动作",
                "对模特说：“一手插兜或轻搭腰侧，另一手放松或轻拨头发。”"
            )
            tooStraight && abs(headTiltDeg) < 4.0 -> CoachAdvice(
                metrics,
                "身体正对镜头偏板正，侧转一点更有线条感",
                "对模特说：“肩膀轻侧 15°，头微歪一点，下巴轻收看镜头。”"
            )
            abs(centerX - 0.5f) < 0.08f -> CoachAdvice(
                metrics,
                "试试把人物放到左右三分线上，画面更高级",
                "轻微平移手机，把人物落在九宫格竖线上留出呼吸感"
            )
            else -> CoachAdvice(
                metrics,
                "状态很棒！直接按原相机快门出满血高清图",
                nextPreset(fallbackIdx).script
            )
        }
    }
}
