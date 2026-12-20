// Offline signaling using private temporary files. Never connect to a real user session.
const { chromium } = require('playwright')
const fs = require('node:fs')
const { pathToFileURL } = require('node:url')
const dir = process.argv[2]

async function probe() {
    const browser = await chromium.launch({ channel: 'chrome', headless: true })
    try {
        const page = await browser.newPage()
        page.setDefaultTimeout(9000)
        await page.goto(pathToFileURL(dir + '/peak-peer.html').href)
        const offer = await page.evaluate(async () => {
            const events = {}
            window.framesReceived = new Set()
            window.Peak = { emit(kind, value) {
                if (kind === 'image') {
                    const packet = JSON.parse(value)
                    if (packet.image === 'X'.repeat(210000)) framesReceived.add(packet.frame)
                } else events[kind] = value
            } }
            await start()
            return events.offer
        })
        fs.writeFileSync(dir + '/tmp', offer)
        fs.renameSync(dir + '/tmp', dir + '/offer')
        for (let i = 0; i < 60 && !fs.existsSync(dir + '/answer'); ++i) {
            await new Promise(resolve => setTimeout(resolve, 100))
        }
        await page.evaluate(sdp => answer(sdp), fs.readFileSync(dir + '/answer', 'utf8'))
        await page.waitForFunction(() => framesReceived.size >= 12)
        fs.writeFileSync(dir + '/ok', 'ok')
        console.log('WebKit → Chrome, 12 × 210000 bytes verified')
    } finally {
        await browser.close()
    }
}
probe().catch(error => { console.error(error.message); process.exitCode = 1 })
