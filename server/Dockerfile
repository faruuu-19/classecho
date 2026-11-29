FROM python:3.12-slim
WORKDIR /app
COPY server/requirements.txt /app/requirements.txt
RUN pip install --no-cache-dir -r requirements.txt && useradd --create-home --uid 10001 classecho && mkdir /data && chown classecho:classecho /data
COPY --chown=classecho:classecho server/relay.py /app/relay.py
USER classecho
ENV CLASSECHO_HOST=0.0.0.0 PORT=8766 CLASSECHO_DATA=/data PYTHONUNBUFFERED=1
EXPOSE 8766
VOLUME ["/data"]
CMD ["python", "relay.py"]
