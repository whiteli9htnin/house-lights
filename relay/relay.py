"""House Lights away-from-home relay.

Runs on the home PC. Tailscale Funnel publishes it at https://<pc>.ts.net/lights, and it passes
the app's requests on to the WLED controllers on the home network.

Every request must carry a secret key (X-Key header, or ?k= for the live-view websocket).
The main key lives in relay.key next to this file. guest-keys.json, {"name": "key"}, holds one key per
person given a private link; delete a line to cut that link off. Neither is ever committed to git.
/app serves the app itself (lights.htm next to this file) with no key: it holds nothing secret, and a
private link carries its key after the #, which browsers never send to a server.
Only the light controllers below can be reached, and only the paths the app uses.
"""
import asyncio, hmac, json, pathlib, re, secrets, sys
from aiohttp import web, ClientSession, ClientTimeout, WSMsgType
from aiohttp.abc import AbstractAccessLogger


class QuietLog(AbstractAccessLogger):
    def log(self, request, response, time):
        ua = request.headers.get('User-Agent', '')[:60]
        self.logger.info('%s %s %s %.2fs %s', response.status, request.method, request.path, time, ua)

HERE = pathlib.Path(__file__).resolve().parent
KEY_FILE = HERE / 'relay.key'
GUEST_FILE = HERE / 'guest-keys.json'
PAGE = HERE / 'lights.htm'
CONTROLLERS = ['192.168.1.235', '192.168.1.120']  # in the order a new phone lists them
PORT = 8734

if not KEY_FILE.exists():
    KEY_FILE.write_text(secrets.token_urlsafe(32))
KEY = KEY_FILE.read_text().strip().encode()

# what the app is allowed to do on a controller
READ = re.compile(r'^/(json(/(state|info|eff|pal|live|cfg|nodes))?|[\w.-]+\.json)?$')
WRITE = {'/json/state', '/json/cfg', '/json', '/upload'}
SECRET = {'/remote.json', '/wsec.json'}  # the main key, and Wi-Fi passwords
UPLOADS = {b'holidays.json', b'house.json'}

CORS = {
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Headers': 'X-Key, Content-Type',
    'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
    'Access-Control-Max-Age': '600',
}


def key_ok(req):
    k = (req.headers.get('X-Key') or req.query.get('k') or '').encode()
    keys = [KEY]
    try:  # read every time, so removing a guest works right away
        keys += [v.encode() for v in json.loads(GUEST_FILE.read_text()).values() if len(v) >= 32]
    except FileNotFoundError:
        pass
    except Exception:
        pass  # a damaged file lets no guest in
    return any([hmac.compare_digest(k, x) for x in keys])


@web.middleware
async def guard(req, handler):
    if req.method == 'OPTIONS':
        return web.Response(headers=CORS)
    if req.path in ('/app', '/lights/app'):
        return await handler(req)
    if not key_ok(req):
        await asyncio.sleep(1)  # slow down guessing
        return web.Response(status=403, text='forbidden', headers=CORS)
    resp = await handler(req)
    if not isinstance(resp, web.WebSocketResponse):
        resp.headers.update(CORS)
    return resp


async def ping(req):
    return web.json_response({'ok': True, 'zones': CONTROLLERS})


async def page(req):
    if not PAGE.exists():
        return web.Response(status=404)
    return web.Response(body=PAGE.read_bytes(), content_type='text/html', charset='utf-8', headers={
        'Cache-Control': 'no-cache', 'Referrer-Policy': 'no-referrer', 'X-Robots-Tag': 'noindex',
        'X-Frame-Options': 'DENY', 'X-Content-Type-Options': 'nosniff'})


async def proxy(req):
    ip, tail = req.match_info['ip'], '/' + req.match_info['tail']
    if ip not in CONTROLLERS:
        return web.Response(status=404, text='unknown zone')
    body = None
    if req.method == 'GET':
        if not READ.match(tail) or tail in SECRET:
            return web.Response(status=403, text='path not allowed')
    elif req.method == 'POST':
        if tail not in WRITE:
            return web.Response(status=403, text='path not allowed')
        body = await req.read()
        names = re.findall(rb'filename\*?="?/?([^";\r\n]*)', body) if tail == '/upload' else []
        if tail == '/upload' and (not names or any(n not in UPLOADS for n in names)):
            return web.Response(status=403, text='file not allowed')
    else:
        return web.Response(status=405)
    headers = {k: v for k, v in req.headers.items() if k.lower() == 'content-type'}
    try:
        async with req.app['http'].request(req.method, f'http://{ip}{tail}', data=body, headers=headers,
                                           timeout=ClientTimeout(total=8)) as r:
            data = await r.read()
            return web.Response(status=r.status, body=data, content_type=r.content_type)
    except Exception:
        return web.Response(status=502, text='controller not reachable')


async def live(req):
    ip = req.match_info['ip']
    if ip not in CONTROLLERS:
        return web.Response(status=404)
    client = web.WebSocketResponse(heartbeat=20)
    await client.prepare(req)
    try:
        async with req.app['http'].ws_connect(f'ws://{ip}/ws', timeout=6) as ctl:
            async def up():
                async for m in client:
                    if m.type == WSMsgType.TEXT:
                        await ctl.send_str(m.data)
            async def down():
                async for m in ctl:
                    if m.type == WSMsgType.BINARY:
                        await client.send_bytes(m.data)
                    elif m.type == WSMsgType.TEXT:
                        await client.send_str(m.data)
            tasks = [asyncio.create_task(up()), asyncio.create_task(down())]
            await asyncio.wait(tasks, return_when=asyncio.FIRST_COMPLETED)
            for t in tasks:
                t.cancel()
    except Exception:
        pass
    await client.close()
    return client


async def start(app):
    app['http'] = ClientSession()


async def stop(app):
    await app['http'].close()


def main():
    app = web.Application(middlewares=[guard], client_max_size=2 * 1024 * 1024)
    app.on_startup.append(start)
    app.on_cleanup.append(stop)
    # Funnel may or may not strip the /lights prefix, so accept both.
    for pre in ('', '/lights'):
        app.router.add_get(pre + '/ping', ping)
        app.router.add_get(pre + '/app', page)
        app.router.add_get(pre + '/z/{ip}/ws', live)
        app.router.add_route('*', pre + '/z/{ip}/{tail:.*}', proxy)
    import logging
    logging.basicConfig(filename=str(HERE / 'relay.log'), level=logging.INFO, format='%(asctime)s %(message)s')
    web.run_app(app, host='127.0.0.1', port=PORT, print=None,
                access_log_class=QuietLog)


if __name__ == '__main__':
    main()
