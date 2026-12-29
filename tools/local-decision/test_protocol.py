import json
from pathlib import Path
import tempfile
import unittest

from protocol import Request, load_json, result


class ProtocolTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.path = Path(self.temp.name) / 'request.json'
        self.data = {'schemaVersion': 1, 'requestId': 'request-1', 'projectId': 'photo-1',
            'baseRevision': 'revision-1', 'instruction': 'Make black and white',
            'candidates': [{'id': 'keep_current', 'description': 'Do not change'},
                           {'id': 'bw', 'description': 'Black and white'}]}

    def tearDown(self):
        self.temp.cleanup()

    def request(self):
        self.path.write_text(json.dumps(self.data))
        return Request.read(self.path)

    def test_unknown_executable_field_refused(self):
        self.data['commands'] = [{'op': 'delete'}]
        with self.assertRaises(ValueError): self.request()

    def test_duplicate_and_missing_abstain_candidates_refused(self):
        self.data['candidates'][1]['id'] = 'keep_current'
        with self.assertRaises(ValueError): self.request()
        self.data['candidates'][0]['id'] = 'crop'
        self.data['candidates'][1]['id'] = 'bw'
        with self.assertRaises(ValueError): self.request()

    def test_duplicate_json_keys_and_nonfinite_numbers_refused(self):
        for value in ['{"a":1,"a":2}', '{"a": NaN}', '{"a": Infinity}']:
            self.path.write_text(value)
            with self.assertRaises(ValueError): load_json(self.path)

    def test_oversized_request_refused_before_parse(self):
        self.path.write_bytes(b' ' * 32769)
        with self.assertRaises(ValueError): load_json(self.path)

    def test_image_url_and_symlink_refused(self):
        self.data['imagePath'] = 'https://example.com/image.png'
        with self.assertRaises(ValueError): self.request()
        image = Path(self.temp.name) / 'local.png'; image.write_bytes(b'not an image')
        link = image.with_name('linked.png'); link.symlink_to(image)
        self.data['imagePath'] = str(link)
        with self.assertRaises(ValueError): self.request()

    def test_result_echoes_revision_and_never_applies(self):
        request = self.request()
        response = result(request, {'bw': .9, 'keep_current': .1}, {}, 'probability', 1, .6, .15)
        self.assertEqual('bw', response['selectedCandidateId'])
        self.assertEqual('revision-1', response['baseRevision'])
        self.assertFalse(response['automaticallyApplied'])

    def test_bad_or_unknown_scores_refused(self):
        request = self.request()
        for scores in [{'unknown': .9, 'keep_current': .1}, {'bw': float('nan'), 'keep_current': .1},
                       {'bw': .9, 'keep_current': .9}]:
            with self.assertRaises(ValueError): result(request, scores, {}, 'probability', 1, .6, .15)

    def test_cosine_is_not_a_probability_and_ambiguous_abstains(self):
        request = self.request()
        response = result(request, {'bw': .85, 'keep_current': .84}, {}, 'cosine_similarity', 1, .25, .04)
        self.assertIsNone(response['selectedCandidateId'])
        self.assertEqual('cosine_similarity', response['scoreKind'])
        with self.assertRaises(ValueError): result(request, {'bw': 1.01, 'keep_current': .8}, {}, 'cosine_similarity', 1, .25, .04)


if __name__ == '__main__': unittest.main()
