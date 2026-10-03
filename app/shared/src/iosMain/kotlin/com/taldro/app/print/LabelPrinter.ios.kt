package com.taldro.app.print

import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.SheetSpec
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGContextFillRect
import platform.CoreGraphics.CGContextSetShouldAntialias
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.UIKit.NSFontAttributeName
import platform.UIKit.NSForegroundColorAttributeName
import platform.UIKit.UIBezierPath
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UIGraphicsPDFRenderer
import platform.UIKit.UIGraphicsPDFRendererContext
import platform.UIKit.UIPrintInfo
import platform.UIKit.UIPrintInfoOutputType
import platform.UIKit.UIPrintInteractionController
import platform.UIKit.drawAtPoint
import platform.UIKit.sizeWithAttributes
import kotlin.math.PI

/**
 * iOS's print flow (spec "Printing"): the same A4 sheet Android prints, drawn from the same [LabelDrawing] pages
 * into a PDF and handed to `UIPrintInteractionController`, which owns the printer choice, the copies and the
 * spooling. Like Android it returns as soon as the sheet is presented. The PDF's own page is A4 with the sheet's
 * margins measured from the paper's edge, so a printer that scales to its printable area is the one thing that
 * can move a label; the print dialog's own preview shows that before anything is printed.
 */
actual fun printLabels(
    labels: List<Label>,
    spec: SheetSpec,
    jobName: String,
) {
    val controller = UIPrintInteractionController.sharedPrintController
    controller.printInfo =
        UIPrintInfo.printInfo().apply {
            outputType = UIPrintInfoOutputType.UIPrintInfoOutputGeneral
            this.jobName = jobName
        }
    controller.printingItem = labelSheetPdf(labels, spec)
    controller.presentAnimated(true, completionHandler = null)
}

/** The sheet as PDF bytes: one A4 page per [LabelDrawing] page, in points, top-left origin like UIKit's. */
@OptIn(ExperimentalForeignApi::class)
fun labelSheetPdf(
    labels: List<Label>,
    spec: SheetSpec,
): NSData {
    val bounds = CGRectMake(0.0, 0.0, LabelDrawing.pageWidthPt.toDouble(), LabelDrawing.pageHeightPt.toDouble())
    val pages = LabelDrawing.pages(labels, spec)
    return UIGraphicsPDFRenderer(bounds).PDFDataWithActions { context ->
        context ?: return@PDFDataWithActions
        pages.forEach { ops ->
            context.beginPage()
            ops.forEach { draw(context, it) }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun draw(
    context: UIGraphicsPDFRendererContext,
    op: LabelDrawing.Op,
) {
    val cg = context.CGContext
    when (op) {
        is LabelDrawing.Op.Module -> {
            // Square modules want no antialiasing: a soft edge between two dark modules is a grey seam.
            CGContextSetShouldAntialias(cg, false)
            UIColor.blackColor.setFill()
            CGContextFillRect(
                cg,
                CGRectMake(
                    op.left.toDouble(),
                    op.top.toDouble(),
                    (op.right - op.left).toDouble(),
                    (op.bottom - op.top).toDouble(),
                ),
            )
            CGContextSetShouldAntialias(cg, true)
        }
        is LabelDrawing.Op.TextLine -> drawText(op)
        is LabelDrawing.Op.MarkBox -> {
            val path =
                UIBezierPath.bezierPathWithRect(
                    CGRectMake(
                        op.left.toDouble(),
                        op.top.toDouble(),
                        (op.right - op.left).toDouble(),
                        (op.bottom - op.top).toDouble(),
                    ),
                )
            stroke(path, op.stroke, op.rgb)
        }
        is LabelDrawing.Op.MarkArc -> {
            // UIKit's angles run clockwise on screen, so PI to 2 PI clockwise is the upper half: an arm.
            val path =
                UIBezierPath.bezierPathWithArcCenter(
                    CGPointMake(op.centreX.toDouble(), op.centreY.toDouble()),
                    radius = op.radius.toDouble(),
                    startAngle = PI,
                    endAngle = 2 * PI,
                    clockwise = true,
                )
            stroke(path, op.stroke, op.rgb)
        }
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun drawText(op: LabelDrawing.Op.TextLine) {
    val font = UIFont.systemFontOfSize(op.sizePt.toDouble())
    val attributes =
        mapOf<Any?, Any?>(NSFontAttributeName to font, NSForegroundColorAttributeName to UIColor.blackColor)
    val (shown, x) =
        LabelDrawing.fitLine(op) { text ->
            (text as NSString).sizeWithAttributes(attributes).useContents { width }.toFloat()
        }
    // drawAtPoint places the top of the line box; the ascender is the distance from there to the baseline.
    (shown as NSString).drawAtPoint(
        CGPointMake(x.toDouble(), op.baseline.toDouble() - font.ascender),
        withAttributes = attributes,
    )
}

private fun stroke(
    path: UIBezierPath,
    width: Float,
    rgb: Int,
) {
    UIColor
        .colorWithRed(
            (rgb shr 16 and 0xFF) / 255.0,
            (rgb shr 8 and 0xFF) / 255.0,
            (rgb and 0xFF) / 255.0,
            1.0,
        ).setStroke()
    path.lineWidth = width.toDouble()
    path.stroke()
}
