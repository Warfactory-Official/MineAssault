#!/usr/bin/env python3
"""Deliberately convert a Modular Warfare archive into a reviewable MAPack candidate.

Example:
  python3 tools/mw_to_mapack.py --archive /path/to/modularwarfare.zip --work /tmp/mw-work
"""
import argparse
from contextlib import nullcontext
from pathlib import Path
import sys
import tempfile
import zipfile

from mapack_conversion import UPSTREAM, run_candidate


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--archive', required=True, type=Path,
                        help='unpacked Modular Warfare archive directory or ZIP containing pack archives')
    parser.add_argument('--work', required=True, type=Path, help='scratch extraction/conversion directory')
    parser.add_argument('--tier', choices=('T1', 'T2'), default='T2', help='proposed review tier (default: T2)')
    parser.add_argument('--name', help='label for this conversion candidate')
    parser.add_argument('--no-basic', action='store_true')
    parser.add_argument('--mw-preset-reload', action='store_true')
    parser.add_argument('--self-contained', action='store_true')
    parser.add_argument('-j', '--workers', type=int, default=None)
    args = parser.parse_args()
    converter = UPSTREAM / 'convert_mineassault.py'
    if not converter.is_file():
        parser.error(f'Modular Warfare converter missing: {converter}')
    args.work.mkdir(parents=True, exist_ok=True)
    archive_source = args.archive.resolve()
    temp_context = nullcontext(archive_source)
    if archive_source.is_file():
        if not zipfile.is_zipfile(archive_source):
            parser.error(f'archive is neither a directory nor a ZIP: {archive_source}')
        temp_context = tempfile.TemporaryDirectory(prefix='mw-archive-', dir=args.work)
    elif not archive_source.is_dir():
        parser.error(f'Modular Warfare archive path does not exist: {archive_source}')

    with temp_context as temp_directory:
        if archive_source.is_file():
            archive_input = Path(temp_directory)
            with zipfile.ZipFile(archive_source) as archive_zip:
                root = archive_input.resolve()
                for entry in archive_zip.infolist():
                    if Path(entry.filename).is_absolute() or not (root / entry.filename).resolve().is_relative_to(root):
                        parser.error(f'unsafe ZIP path in archive: {entry.filename}')
                archive_zip.extractall(archive_input)
        else:
            archive_input = archive_source
        inputs = [str(archive_source), str(args.work.resolve())]

        def command(output: Path) -> list[str]:
            result = [sys.executable, str(converter), str(archive_input), str(args.work.resolve()), str(output)]
            if args.no_basic:
                result.append('--no-basic')
            if args.mw_preset_reload:
                result.append('--mw-preset-reload')
            if args.self_contained:
                result.append('--self-contained')
            if args.workers is not None:
                result.extend(('-j', str(args.workers)))
            return result

        run_candidate('modular-warfare', args.tier, inputs, command, args.name)


if __name__ == '__main__':
    main()
