# Telegram importer distribution

The image includes the installed Python package inventory in
`/app/python-packages.json` (pip inspect). Each entry identifies the version,
metadata directory and license information declared by the distributor.
Keep the original package directories and their `.dist-info` notices together.

FFmpeg comes from Debian. Keep `/usr/share/doc/ffmpeg/copyright` and the
copyright files for the linked libraries in `/usr/share/doc/`. When distributing
an image, record the installed package versions with `dpkg-query -W` and
provide corresponding source wherever the relevant licenses require it.
See [FFmpeg licensing](https://ffmpeg.org/legal.html).

These notices do not grant rights to the media processed by the importer.
