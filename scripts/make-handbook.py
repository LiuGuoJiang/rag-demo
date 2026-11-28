import argparse
from pathlib import Path

from reportlab.lib.colors import HexColor, white
from reportlab.lib.pagesizes import A5
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.pdfgen.canvas import Canvas

parser = argparse.ArgumentParser()
parser.add_argument('--font', required=True, help='Path to a TrueType font with simplified Chinese glyphs')
args = parser.parse_args()
root = Path(__file__).resolve().parent.parent
destination = root / 'src/main/resources/static/expense-handbook.pdf'
pdfmetrics.registerFont(TTFont('Handbook', args.font))
pages = [
    ('首次提交报销', [
        '进入财务工作台，选择「新建报销单」。',
        '填写费用用途、发生日期和成本中心。',
        '上传发票和付款凭证，核对金额后提交审批。',
        '这一步适用于首次提交的费用。',
    ]),
    ('退回后的补正流程', [
        '进入「我的报销」，打开状态为「已退回」的那张原单。',
        '查看退回原因，修改错误字段或补传缺失附件。',
        '检查修改后的内容，在原单底部点击「重新提交」。',
        '重新提交沿用原报销单编号。',
    ]),
    ('查看与处理审批进度', [
        '进入「我的报销」，选择单据查看当前审批节点。',
        '状态为「审批中」时，可以查看节点和审批记录。',
        '审批通过后，在单据详情中查看付款进度。',
    ]),
]
canvas = Canvas(str(destination), pagesize=A5, invariant=1)
canvas.setTitle('报销操作手册')
width, height = A5
for number, (title, lines) in enumerate(pages, 1):
    canvas.setFillColor(white)
    canvas.rect(0, 0, width, height, fill=1, stroke=0)
    canvas.setFillColor(HexColor('#e8eef7'))
    canvas.rect(0, height - 95, width, 95, fill=1, stroke=0)
    canvas.setFillColor(HexColor('#152d4f'))
    canvas.setFont('Handbook', 13)
    canvas.drawString(31, height - 42, '报销操作手册')
    canvas.setFont('Handbook', 20)
    canvas.drawString(31, height - 73, title)
    canvas.setFont('Handbook', 12)
    for index, line in enumerate(lines, 1):
        canvas.drawString(31, height - 95 - index * 38, line)
    canvas.setFillColor(HexColor('#536780'))
    canvas.setFont('Handbook', 10)
    canvas.drawString(31, 36, '课程演示资料')
    canvas.drawRightString(width - 31, 36, f'第 {number} 页')
    canvas.showPage()
canvas.save()
