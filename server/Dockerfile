FROM python:3.13-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PIP_DISABLE_PIP_VERSION_CHECK=1 ICON_GALLERY_DATA=/data
WORKDIR /src
RUN pip install --no-cache-dir "fastapi>=0.115" "uvicorn[standard]>=0.30" "pydantic>=2.7" "python-multipart>=0.0.9" \
      "pillow>=11.3" "pillow-heif>=0.20" "resvg-py>=0.1" "mcp<2" "pytest>=8" "httpx>=0.27"
COPY pyproject.toml README.md LICENSE ./
COPY icon_gallery ./icon_gallery
COPY tests ./tests
RUN pip install --no-cache-dir --no-deps . \
 && useradd --uid 1000 --create-home gallery \
 && mkdir -p /data && chown gallery /data
USER gallery
EXPOSE 8870
HEALTHCHECK --interval=30s --timeout=5s --start-period=15s \
  CMD python -c "import os,urllib.request;urllib.request.urlopen('http://127.0.0.1:%s/api/v1/health' % os.environ.get('ICON_GALLERY_PORT','8870'))"
CMD ["icon-gallery", "serve"]
