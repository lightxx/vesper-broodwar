#!/usr/bin/env python3
"""Offline checks for the chat boundary. No model or game installation required."""

import io
import json
import runpy
import sys
import unittest
from pathlib import Path
from unittest.mock import patch


chat = runpy.run_path(str(Path(__file__).with_name("vesper-chat.py")))
state = "style=DEFENSE, lead=none, targets s0=Orange Zerg west (20,88)"


class ConversationCheck(unittest.TestCase):
    def test_one_way_feedback_and_audience_boundaries(self):
        requests = []

        def fake_model(command, prompt, *args):
            requests.append(json.loads(prompt.splitlines()[-1]))
            return dict(guard="keep", focus="keep", maneuver="plan_auto" if len(requests) == 1 else "keep",
                        reply="This draft was never sent.", launch_quote="")

        lines = [
            f"1\tteam\tfirst\tAlly A\t{state}\tnone\tVesper, take the lead.",
            "0\tfeedback\t1\tRally postponed.",
            "0\tfeedback\t1\tDuplicate.",
            "0\tfeedback\tbogus",
            f"2\tprivate\tfirst\tAlly A\t{state}\tnone\tA private question?",
            "0\tfeedback\t2\tPrivate reply.",
            f"3\tprivate\tsecond\tAlly B\t{state}\tnone\tHello?",
            f"4\tteam\tsecond\tAlly B\t{state}\tnone\tWhat happened?",
            f"5\tprivate\tfirst\tAlly A\t{state}\tnone\tFollow up.",
            "6\tlobby\tfirst\tAlly A\tWaiting\tnone\tHello.",
        ]
        stream = io.TextIOWrapper(io.BytesIO(("\n".join(lines)+"\n").encode()))
        output = io.StringIO()
        with patch.dict(chat["main"].__globals__, complete=fake_model), \
                patch.object(sys, "argv", ["chat"]), patch.object(sys, "stdin", stream), \
                patch.object(sys, "stdout", output):
            chat["main"]()
        self.assertEqual(len(output.getvalue().splitlines()), 6)
        self.assertEqual(len(requests), 6)
        for i in [0, 1, 2, 5]:
            self.assertEqual(requests[i]["recent"], [])
        self.assertEqual([x["vesper"] for x in requests[3]["recent"]], ["Rally postponed."])
        self.assertEqual([x["vesper"] for x in requests[4]["recent"]], ["Private reply."])
        self.assertNotIn("never sent", json.dumps(requests))

    def test_only_confirmed_tactical_exchanges_survive_the_recent_window(self):
        archive = chat["Conversation"]()
        for i in range(10):
            archive.remember(str(i), i, {"text": str(i)}, ["keep", "keep", "plan_auto"])
            archive.confirm(str(i), "Preparing.")
        archive.remember("10", 10, {"text": "No host answer."}, ["keep", "keep", "go_current"])
        archive.remember("11", 11, {"text": "Hello."}, ["keep"] * 3)
        archive.confirm("11", "Hi!")
        self.assertEqual(len(archive.context(11)["recent"]), 6)
        self.assertEqual(archive.context(11)["earlier_decisions"], [])
        later = archive.context(1000)
        self.assertEqual(later["recent"], [])
        self.assertEqual([x["text"] for x in later["earlier_decisions"]], ["6", "7", "8", "9"])

    def test_launch_binding_and_target_references(self):
        message = {"channel": "team", "status": state, "latest": {"text": "Vesper, move now!"}}

        def infer(maneuver, quote="", guard="keep", focus="keep"):
            result = dict(guard=guard, focus=focus, maneuver=maneuver, reply="Acknowledged.", launch_quote=quote)
            with patch.dict(chat["infer"].__globals__, complete=lambda *a: result):
                return chat["infer"](message, None)[0]

        order = message["latest"]["text"]
        for action in ("attack", "go_current", "go_auto", "go_ping", "go_s0"):
            self.assertRaises(ValueError, infer, action, "move now!")
            self.assertRaises(ValueError, infer, action)
            self.assertEqual(infer(action, order)[2], action)
        self.assertRaises(ValueError, infer, "plan_s0", order)
        self.assertRaises(ValueError, infer, "go_s7", order)
        self.assertRaises(ValueError, infer, "go_s0", order, "home")
        self.assertRaises(ValueError, infer, "plan_auto", "", "keep", "air")
        self.assertRaises(ValueError, infer, "go_20,88", order)
        message["status"] = state + ", counterplan=staging"
        self.assertRaises(ValueError, infer, "go_auto", order)
        self.assertEqual(infer("attack", order)[2], "attack")
        message["latest"]["text"] = "I'm in position."
        self.assertEqual(infer("ready")[2], "ready")
        message["status"] = state
        self.assertRaises(ValueError, infer, "ready")
        message["channel"] = "lobby"
        self.assertRaises(ValueError, infer, "plan_auto")
        message.update(channel="private", status="style=FULL")
        self.assertRaises(ValueError, infer, "go_auto", order)


if __name__ == "__main__":
    unittest.main()
