import unittest
from remote import DesktopRelay

class MediaTest(unittest.TestCase):
    def setUp(self):
        self.t = 200
        self.r = DesktopRelay(lambda: self.t)
        self.host = dict(share='a'*32, pin='12345678', control=True, files=True, sound=True, virtualMic=True)
        self.client = dict(share='a'*32, client='b'*32)
        self.r.mac(self.host)
        self.phone('join')
        self.mac()

    def phone(self, op, **kw):
        return self.r.phone({**self.client,'op':op, **kw},owner=True)

    def mac(self, **kw):
        return self.r.mac({**self.client, **self.host, **kw})

    def test_direct_requires_current_viewer_and_fallback(self):
        self.phone('read', offer='v=0', direct=True)
        reply = self.mac(answer='v=0')
        self.assertEqual('v=0',reply['offer'])
        self.assertTrue(reply['direct'])
        self.assertEqual('v=0',self.phone('read')['answer'])
        self.assertFalse(self.mac()['direct'])
        self.phone('leave')
        self.assertNotIn('answer',self.phone('join'))
        self.assertNotIn('offer',self.mac())
        self.assertFalse(self.mac(op='frame',client='f'*32,frame='a'*32,image='/9j/2Q==')['ok'])

    def test_view_scoping(self):
        self.mac(windows=[dict(id='12',name='Demo')])
        self.assertFalse(self.phone('view',window='99')['ok'])
        self.assertTrue(self.phone('view',window='12')['ok'])
        self.assertEqual('12',self.mac()['window'])
        self.assertFalse(self.mac(op='frame',window='',frame='c'*32,image='/9j/2Q==')['ok'])
        self.mac(op='frame',window='12',frame='c'*32,image='/9j/2Q==')
        self.assertFalse(self.phone('read')['control'])
        self.assertFalse(self.phone('command',id='a'*32,frame='c'*32,kind='enter')['ok'])

    def test_media_lease_read_only_and_limits(self):
        self.assertTrue(self.phone('audio',mic='AAAA',listen=True)['ok'])
        self.assertEqual(['AAAA'],self.mac(op='audio',speaker='AAAA')['mic'])
        self.assertEqual(['AAAA'],self.phone('audio',listen=True)['speaker'])
        self.mac(control=False)
        self.assertFalse(self.phone('audio',mic='AAAA')['ok'])
        self.assertFalse(self.phone('file',put='AAAA',id='d'*32,index=0,name='hi',count=1)['ok'])
        self.mac()
        self.assertFalse(self.phone('audio',mic='X'*50000)['ok'])
        self.t += 13
        self.assertFalse(self.phone('audio')['ok'])

    def test_chunk_order_and_viewer_boundary(self):
        block = dict(put='AAAA',id='c'*32,index=0,name='hi',count=2)
        self.assertFalse(self.phone('file',**dict(block,index=1))['ok'])
        self.assertTrue(self.phone('file',**block)['ok'])
        self.assertFalse(self.phone('file',**dict(block,count=2000))['ok'])
        self.assertTrue(self.phone('file',**dict(block,index=1))['ok'])
        self.assertEqual('hi',self.mac()['incoming']['name'])
        self.assertEqual('AAAA',self.mac(op='file',get='c'*32,index=1)['data'])
        self.phone('leave')
        self.phone('join')
        self.assertFalse(self.mac(op='file',get='c'*32,index=1)['ok'])

    def test_parallel_media_does_not_consume_command_or_extend_lease(self):
        self.mac(op='frame',frame='d'*32,image='/9j/2Q==')
        uid = 'e'*32
        self.assertTrue(self.phone('command',frame='d'*32,kind='suggest',text='保存',id=uid)['ok'])
        self.mac(op='audio',speaker='AAAA')
        self.mac(op='frame',frame='e'*32)
        self.assertEqual(uid,self.mac()['command']['id'])
        self.assertNotIn('command',self.mac())
        self.mac(ack=uid,result='done',suggestion='保存')
        self.assertEqual('保存',self.phone('read')['suggestion'])
        self.t += 8
        self.mac()
        self.phone('audio',listen=True)
        self.t += 5
        self.assertFalse(self.phone('read')['ok'])

    def test_transfer_bounds_revocation_and_expiry(self):
        block = dict(put='AAAA',id='c'*32,index=0,name='hi',count=1)
        for bad in [dict(name='../x'),dict(name='.hidden'),dict(put='?'),dict(count=129),dict(put='A'*131076)]:
            self.assertFalse(self.phone('file',**{**block,**bad})['ok'])
        self.assertTrue(self.phone('file',**block)['ok'])
        self.mac(control=False)
        self.assertFalse(self.mac(op='file',get='c'*32,index=0)['ok'])
        self.mac()
        self.assertTrue(self.mac(op='file',**block)['ok'])
        self.assertEqual('AAAA',self.phone('file',get='c'*32,index=0)['data'])
        for _ in range(24):
            self.t += 8
            self.mac()
            self.phone('read')
        self.assertFalse(self.phone('file',get='c'*32,index=0)['ok'])

    def test_direct_uses_only_ids_then_recovers_full_frames(self):
        self.mac(op='frame',frame='a'*32,image='/9j/2Q==')
        self.assertIn('image',self.phone('read'))
        self.mac(op='frame',frame='b'*32)
        self.assertNotIn('image',self.phone('read',direct=True))
        self.assertTrue(self.phone('read',direct=False)['ok'])
        self.assertFalse(self.mac()['direct'])
        self.mac(op='frame',frame='c'*32,image='/9j/2Q==')
        self.assertEqual('c'*32,self.phone('read')['frame'])
