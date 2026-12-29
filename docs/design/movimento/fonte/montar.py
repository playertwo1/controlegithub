"""Junta os quadros PNG de gerar.js em WebP animado, unindo quadros iguais."""
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path
import sys

from PIL import Image

PAUSA_FINAL_MS = 1200


def animar(args):
    pasta, destino, passo = args
    quadros, tempos, anterior = [], [], None
    for arquivo in sorted(pasta.glob('*.png')):
        imagem = Image.open(arquivo).convert('RGB')
        dados = imagem.tobytes()
        if dados == anterior:
            tempos[-1] += passo
        else:
            quadros.append(imagem)
            tempos.append(passo)
            anterior = dados
    tempos[-1] += PAUSA_FINAL_MS
    saida = destino / f'{pasta.name}.webp'
    quadros[0].save(saida, save_all=True, append_images=quadros[1:], duration=tempos,
                    loop=0, quality=84, method=4, kmin=4, kmax=12)
    Image.open(pasta.with_suffix('.png')).convert('RGB').save(
        destino / 'quadros' / f'{pasta.name}.webp', quality=82, method=6)
    return f'{saida.name}: {len(quadros)} quadros, {saida.stat().st_size // 1024} KB'


if __name__ == '__main__':
    origem, destino, fps = Path(sys.argv[1]), Path(sys.argv[2]), int(sys.argv[3])
    (destino / 'quadros').mkdir(exist_ok=True)
    tarefas = [(p, destino, 1000 // fps) for p in sorted(origem.iterdir()) if p.is_dir()]
    with ProcessPoolExecutor() as grupo:
        print('\n'.join(grupo.map(animar, tarefas)))
