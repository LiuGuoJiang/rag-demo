"""Build the three-page teaching PDF used in lesson 3."""
import argparse
from pathlib import Path

from reportlab.lib.colors import HexColor
from reportlab.lib.pagesizes import A5
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen.canvas import Canvas

PAGES = (
    (
        ("SECTION", "退回补正"),
        ("P01", "退回通知会列出需要修改的字段和缺失材料。打开「我的报销」，在列表里找到状态为「已退回」的那张单据。"),
        ("P02", "修改费用归属或补传附件后，请重新核对本次报销的金额。补正只处理退回原因里列出的问题。"),
        ("P03", "这次补正沿用原报销单编号，原审批记录和退回原因仍可在单据详情中查询。"),
    ),
    (
        ("P04", "核对完成后，在原单底部点击「重新提交」。提交后可以在单据详情里查看新的审批进度。"),
        ("SECTION", "票据补交"),
        ("P05", "电子发票按「报销单编号-发票序号」命名。每张发票上传一次，同一笔开支的文件可以一起核对。"),
        ("P06", "月底缺纸质票据时，请在次月第三个工作日前补交。把原件交到财务服务台二号窗口，交接时出示报销单编号。"),
        ("P07", "纸质票据补交后，财务会在报销单中登记接收时间。寄送材料时可在包裹上标注部门和经办人。"),
        ("SECTION", "差旅预支款核销"),
        ("P08", "差旅结束后办理预支款核销。核销如有余额，将未使用的款项转回公司财务账户，附言注明原预支单编号。"),
    ),
    (
        ("P09", "转账结束后，把银行回单上传到核销记录。详细的转账时间可从银行回单上查询。"),
        ("P10", "核销完成后，可在财务工作台查看核销状态。材料有疑问时，财务会通过同一条记录联系申请人。"),
        ("SECTION", "查看付款进度"),
        ("P11", "审批状态和付款进度分别显示在单据详情里。「审批通过」表示审批流程已经结束。"),
        ("P12", "付款完成后可以在单据详情中查看付款日期和付款金额。查询时请使用对应的报销单编号。"),
    ),
)

def wrapped(text, max_width):
    line = ""
    for character in text:
        if line and pdfmetrics.stringWidth(line + character, "Policy", 11) > max_width:
            yield line
            line = ""
        line += character
    if line:
        yield line


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--font", required=True, help="Path to Noto Sans SC TrueType font")
    args = parser.parse_args()
    pdfmetrics.registerFont(TTFont("Policy", args.font))
    target = Path(__file__).resolve().parent.parent / "src/main/resources/static/samples/chunking-policy.pdf"
    pdf = Canvas(str(target), pagesize=A5, invariant=1)
    pdf.setTitle("报销制度｜文本切分实验")
    width, height = A5
    for number, entries in enumerate(PAGES, 1):
        pdf.setFillColor(HexColor("#e8eef7"))
        pdf.rect(0, height - 62, width, 62, fill=1, stroke=0)
        pdf.setFillColor(HexColor("#142c47"))
        pdf.setFont("Policy", 17)
        pdf.drawString(29, height - 39, "报销制度｜文本切分实验")
        y = height - 92
        for label, body in entries:
            if label == "SECTION":
                pdf.setFont("Policy", 14)
                pdf.drawString(29, y, f"章节 {body}")
                y -= 28
                continue
            pdf.setFont("Policy", 11)
            for line in wrapped(f"{label} {body}", width - 58):
                pdf.drawString(29, y, line)
                y -= 18
            y -= 13
        assert y > 49
        pdf.setFont("Policy", 10)
        pdf.setFillColor(HexColor("#536780"))
        pdf.drawString(29, 31, "课程模拟资料")
        pdf.drawRightString(width - 29, 31, f"第 {number} 页")
        pdf.showPage()
    pdf.save()


if __name__ == "__main__":
    main()
