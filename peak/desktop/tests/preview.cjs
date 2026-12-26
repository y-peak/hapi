const { chromium } = require('playwright')
const fs = require('node:fs')
const { pathToFileURL } = require('node:url')
const dir = process.argv[2]

async function probe() {
    const browser = await chromium.launch({ channel: 'chrome', headless: true })
    try {
        const page = await browser.newPage()
        page.on('pageerror', e => console.error(e.message))
        page.setDefaultTimeout(11000)
        await page.goto(pathToFileURL(dir + '/peak-peer.html').href)
        const offer = await page.evaluate(async cfg => {
            const events = {}
            window.Peak = { emit(kind, value) {
                if (kind === 'video') window.lastVideo = JSON.parse(value)
                if (kind === 'offer') events.offer = value
            } }
            await start(cfg, cfg.length > 0)
            return events.offer
        }, fs.existsSync(dir+'/ice') ? JSON.parse(fs.readFileSync(dir+'/ice','utf8')) : [])
        if (!offer.includes('H264/90000')) throw Error('Missing H.264 offer')
        fs.writeFileSync(dir + '/tmp', offer)
        fs.renameSync(dir + '/tmp', dir + '/offer')
        for (let i = 0; i < 80 && !fs.existsSync(dir + '/answer'); ++i) {
            await new Promise(resolve => setTimeout(resolve, 100))
        }
        await page.evaluate(sdp => answer(sdp), fs.readFileSync(dir + '/answer', 'utf8'))
        await page.waitForFunction(() => window.lastVideo && player.getVideoPlaybackQuality().totalVideoFrames >= 30)
        const result = await page.evaluate(async () => {
            const stats = await connection.getStats()
            const stream = Array.from(stats.values()).find(s => s.type==='inbound-rtp' && s.kind==='video')
            return { ...window.lastVideo, frames:stream.framesDecoded, fps:stream.framesPerSecond,
                bytes:stream.bytesReceived, codec:stats.get(stream.codecId).mimeType }
        })
        console.log(result)
        if (!(result.count > 0) || (result.rttMs !== undefined && (!Number.isInteger(result.rttMs) || result.rttMs < 0))) {
            throw Error('Missing presented frame count or invalid round trip')
        }
        if (result.codec!=='video/H264' || result.frames<30 || result.width!==640 || result.height!==360 ||
            (fs.existsSync(dir+'/ice') && result.route!=='turn')) throw Error('Unexpected video result')
        const packets = JSON.parse(fs.readFileSync(dir+'/packets','utf8'))
        if (!packets[0].key || !packets.some(p=>!p.key)) throw Error('Missing H.264 keyframe/delta')
        const relay = await browser.newPage()
        await relay.goto(pathToFileURL(dir + '/peak-peer.html').href)
        await relay.evaluate(async packets => {
            window.count = 0
            window.Peak = { emit(kind,value) {
                if (kind==='avc') window.avc = value
                if (kind==='relayed') { window.lastPacket = JSON.parse(value); ++window.count }
            } }
            await checkRelay()
            window.relay(packets)
        },packets)
        await relay.waitForFunction(() => window.count===9,null,{timeout:2000})
        console.log('Streaming frames before end of stream:',await relay.evaluate(() => window.count))
        await relay.waitForFunction(() => window.avc==='yes' && window.lastPacket?.id==='8',null,{timeout:4500})
        const received = await relay.evaluate(() => ({...window.lastPacket,count, width:canvas.width,height:canvas.height}))
        if (received.count!==9 || received.width!==640 || received.height!==360) throw Error('Relay decode failure')
        console.log('VideoToolbox → Annex B → WebCodecs',received)
        fs.writeFileSync(dir+'/ok','ok')
    } finally { await browser.close() }
}
probe().catch(error => { console.error(error.message); process.exitCode = 1 })
