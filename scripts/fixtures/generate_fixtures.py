"""Gera as fixtures de teste das fatias 2 e 4 (spec 002 e 004, plan §13).

PDF e DOCX são escritos por bibliotecas Python (reportlab e python-docx), não
pelo PDFBox e pelo POI que o Tika usa pra ler: o teste de extração prova a
leitura de um arquivo de verdade, não a ida e volta da mesma biblioteca.

Rodar da raiz do projeto, sem instalar nada:

    uv run --no-project --with reportlab==5.1.0 --with python-docx==1.2.0 \\
        python scripts/fixtures/generate_fixtures.py

Gera em src/test/resources/fixtures/:
- travel-policy.pdf e travel-policy.docx: a política de viagens fictícia de
  travel-policy.md, com várias páginas no PDF e um marcador (bookmark) por
  seção, como os PDFs de verdade costumam ter;
- tournament-briefing.pdf: as instruções de um torneio fictício pros
  organizadores, de tournament-briefing.md, em uma página. É o documento da
  demo da fatia 4: só o grupo dos organizadores lê, e ele tem o que as regras
  do jogo não têm (premiação, horários);
- blank.pdf: uma página sem texto (PDF escaneado sem OCR se comporta igual);
- protected.pdf: PDF que só abre com senha;
- not-a-docx.docx: um ZIP qualquer com nome de DOCX.
"""

import io
import pathlib
import zipfile

from docx import Document
from docx.shared import Pt
from reportlab.lib.pagesizes import A4
from reportlab.lib.pdfencrypt import StandardEncryption
from reportlab.lib.styles import getSampleStyleSheet
from reportlab.lib.units import cm
from reportlab.pdfgen import canvas
from reportlab.platypus import Flowable, Paragraph, SimpleDocTemplate, Spacer

ROOT = pathlib.Path(__file__).resolve().parents[2]
SOURCES = ROOT / "scripts" / "fixtures"
OUT = ROOT / "src" / "test" / "resources" / "fixtures"


def parse(markdown):
    """Devolve (título, [(nível, texto)]): nível 1 = seção, 0 = parágrafo."""
    title, blocks = None, []
    for block in markdown.strip().split("\n\n"):
        block = " ".join(line.strip() for line in block.splitlines())
        if block.startswith("## "):
            blocks.append((1, block[3:]))
        elif block.startswith("# "):
            title = block[2:]
        else:
            blocks.append((0, block))
    return title, blocks


class Bookmark(Flowable):
    """Marcador do PDF (o sumário lateral do leitor) apontando pra seção que vem a seguir."""

    def __init__(self, title, key):
        super().__init__()
        self.title, self.key = title, key

    def wrap(self, available_width, available_height):
        return 0, 0

    def draw(self):
        self.canv.bookmarkPage(self.key)
        self.canv.addOutlineEntry(self.title, self.key, level=0)


def write_pdf(title, blocks, path):
    styles = getSampleStyleSheet()
    body = styles["BodyText"]
    body.fontSize, body.leading = 12, 17
    story = [Paragraph(title, styles["Title"])]
    for level, text in blocks:
        if level == 1:
            story += [Spacer(1, 0.3 * cm), Bookmark(text, f"section-{len(story)}"),
                      Paragraph(text, styles["Heading2"])]
        else:
            story.append(Paragraph(text, body))
    doc = SimpleDocTemplate(str(path), pagesize=A4, title=title, author="domain-knowledge-ai",
                            leftMargin=2.5 * cm, rightMargin=2.5 * cm,
                            topMargin=2.5 * cm, bottomMargin=2.5 * cm,
                            invariant=1)
    doc.build(story)


def write_docx(title, blocks, path):
    doc = Document()
    doc.styles["Normal"].font.size = Pt(11)
    doc.add_heading(title, level=0)
    for level, text in blocks:
        if level == 1:
            doc.add_heading(text, level=1)
        else:
            doc.add_paragraph(text)
    doc.core_properties.author = "domain-knowledge-ai"
    doc.save(str(path))


def write_blank_pdf(path):
    pdf = canvas.Canvas(str(path), pagesize=A4, invariant=1)
    pdf.showPage()
    pdf.save()


def write_protected_pdf(path):
    encryption = StandardEncryption(userPassword="segredo", ownerPassword="dono")
    pdf = canvas.Canvas(str(path), pagesize=A4, invariant=1, encrypt=encryption)
    pdf.drawString(2 * cm, 27 * cm, "Documento confidencial, protegido por senha.")
    pdf.showPage()
    pdf.save()


def write_not_a_docx(path):
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as archive:
        info = zipfile.ZipInfo("notes.txt", date_time=(2026, 11, 30, 0, 0, 0))
        archive.writestr(info, "Este arquivo é um ZIP comum, não um documento do Word.\n")
    path.write_bytes(buffer.getvalue())


def main():
    title, blocks = parse((SOURCES / "travel-policy.md").read_text(encoding="utf-8"))
    OUT.mkdir(parents=True, exist_ok=True)
    write_pdf(title, blocks, OUT / "travel-policy.pdf")
    write_docx(title, blocks, OUT / "travel-policy.docx")
    title, blocks = parse((SOURCES / "tournament-briefing.md").read_text(encoding="utf-8"))
    write_pdf(title, blocks, OUT / "tournament-briefing.pdf")
    write_blank_pdf(OUT / "blank.pdf")
    write_protected_pdf(OUT / "protected.pdf")
    write_not_a_docx(OUT / "not-a-docx.docx")
    for name in ("travel-policy.pdf", "travel-policy.docx", "tournament-briefing.pdf", "blank.pdf",
                 "protected.pdf", "not-a-docx.docx"):
        print(f"{name}: {(OUT / name).stat().st_size} bytes")


if __name__ == "__main__":
    main()
