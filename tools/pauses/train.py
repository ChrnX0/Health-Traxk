"""Trains the network that looks for signs of pauses in the breathing, and writes its weights as the app reads them.

python train.py FOLDER pauses.bin     six minutes on four cores

FOLDER is what recordings.py wrote. The nights in kept-apart.txt never come in here: they are for judge.py."""
import multiprocessing, os, sys, time

import numpy as np
import torch
from torch import nn
from torch.nn import functional as F

import pauses as P

ROUNDS, TOGETHER, PIECE = 36, 16, 540          # times through all nights, pieces in a step of the training, tens of seconds in a piece: 90 minutes
RATE, DECAY, WARM_UP = 4e-3, .02, .15          # AdamW: the highest rate, the pull towards zero, the share of the steps in which the rate rises
SLEEP, BEATS = 3, 3000                         # the least of a night to learn from: hours asleep, beats
AN_HOUR = 3600 / P.STEP


class Block(nn.Module):
    def __init__(self, size, apart):
        super().__init__()
        self.wide = nn.Conv1d(size, size, 7, padding=3 * apart, dilation=apart, bias=False)
        self.even = nn.BatchNorm1d(size)
        self.mix = nn.Conv1d(size, size, 1)
        self.drop = nn.Dropout(.1)

    def forward(self, x): return x + self.drop(self.mix(F.relu(self.even(self.wide(x)))))


class Network(nn.Module):
    """The line of a night, where it has none and how large its swings are, twice a second. -> for each ten seconds, being inside a pause and how many pauses end"""
    def __init__(self):
        super().__init__()
        self.first = nn.Conv1d(2, 16, 9)       # never used: it only takes its turn at the dice, as when the weights of the app were made
        self.fine = nn.Sequential(*[Block(16, apart) for apart in (1, 4, 16)])
        self.down = nn.Conv1d(16, 32, 5, stride=5)
        self.coarse = nn.Sequential(*[Block(32, apart) for apart in (1, 2, 4, 8)])
        self.join = nn.Conv1d(32, 32, 2, stride=2)
        self.says = nn.Conv1d(32, 2, 1)
        self.first = nn.Conv1d(3, 16, 9, stride=2, padding=4)

    def forward(self, x):
        x = self.fine(F.relu(self.first(x)))
        x = self.coarse(F.relu(self.down(x)))
        return self.says(F.relu(self.join(x)))

    def layers(self):
        """In the order they are used, with the evening out folded into the weights before it: [(weights, shifts)]"""
        both = lambda layer: (layer.weight.double().detach().numpy(), layer.bias.double().detach().numpy())
        def block(b):
            by = b.even.weight.double() / torch.sqrt(b.even.running_var.double() + b.even.eps)
            return [((b.wide.weight.double() * by[:, None, None]).detach().numpy(), (b.even.bias.double() - b.even.running_mean.double() * by).detach().numpy()), both(b.mix)]
        out = [both(self.first)]
        for b in self.fine: out += block(b)
        out += [both(self.down)]
        for b in self.coarse: out += block(b)
        return out + [both(self.join), both(self.says)]


def truth(night, n):
    """What the specialists noted, for each of n tens of seconds: the share of it inside a pause, how many pauses end in it, asleep or not"""
    inside, ended, slept = np.zeros((3, n), np.float32)
    for a, b in night["pauses"]:
        last = int(b // P.STEP)
        for i in range(max(int(a // P.STEP), 0), min(n - 1, last) + 1):
            inside[i] = max(inside[i], (min(b, (i + 1) * P.STEP) - max(a, i * P.STEP)) / P.STEP)
        if 0 <= last < n: ended[last] += 1
    for a, b, stage in night["stages"]:
        if P.asleep(stage): slept[max(round(a / P.STEP), 0):max(round(b / P.STEP), 0)] = 1
    return inside, ended, slept


def ready(job):
    """A night as three wrists would give it: [(line, where there is none), its swing] for each, and the truth"""
    name, night = job
    # Through hours and back: in one night of twenty it loses the last ten seconds to rounding, as when the weights of the app were made.
    n = int(min(night["stages"][-1][1], night["beats"][-1]) / 3600 * 3600 // P.STEP)
    views = []
    for i, (error, lost) in enumerate(P.ERRORS.values()):
        x, none = P.line(*P.normal(*P.on_a_wrist(night["beats"], error, lost, P.seed_of(name) + 100_000 * i)), n * P.POINTS)
        x = x.astype(np.float16)               # half the memory: the swing is that of the numbers kept
        views.append((np.stack([x, none.astype(np.float16)]), P.swing(x.astype(np.float32), none)))
    return views, truth(night, n)


def pieces(nights, dice):
    """One piece of each night, from any place of it and by any of its three wrists. -> what goes in, inside a pause, pauses that end, asleep, how much each ten seconds counts"""
    x = np.zeros((len(nights), 3, PIECE * P.POINTS), np.float32)
    x[:, 1] = 1
    inside, ended, slept, counts = np.zeros((4, len(nights), PIECE), np.float32)
    for k, (views, told) in enumerate(nights):
        n = min(PIECE, len(told[0]))
        at = int(dice.integers(0, len(told[0]) - n + 1))
        view, swing = views[dice.integers(len(views))]
        piece = view[:, at * P.POINTS:(at + n) * P.POINTS].astype(np.float32)
        piece[0] /= swing
        x[k, 2] = np.log(swing) + dice.normal(0, .3)
        if dice.random() < .5:                 # half of them lose up to 30 stretches an hour, of 4 to 25 seconds
            for a in dice.uniform(0, n * P.POINTS, dice.poisson(dice.uniform(0, 30) * n / AN_HOUR)):
                gone = slice(int(a), int(a + P.POINTS / P.STEP * dice.uniform(4, 25)))
                piece[0, gone], piece[1, gone] = 0, 1
        x[k, :2, :n * P.POINTS] = piece
        inside[k, :n], ended[k, :n], slept[k, :n] = (v[at:at + n] for v in told)
        counts[k, :n] = np.where(slept[k, :n] > 0, 1, .2)
    return [torch.from_numpy(v) for v in (x, inside, ended, slept, counts)]


def wrong(says, inside, ended, slept, counts):
    """Three errors: being inside a pause, how many end in each ten seconds, how many an hour in the whole piece"""
    ends = F.softplus(says[:, 1])
    a = (F.binary_cross_entropy_with_logits(says[:, 0], inside, reduction="none") * counts).sum() / counts.sum()
    b = ((ends - ended * torch.log(ends + 1e-6)) * counts).sum() / counts.sum()
    hours = slept.sum(1) / AN_HOUR
    k = hours > .3
    rate = lambda v: torch.log1p((v * slept).sum(1)[k] / hours[k])
    return a, b, F.smooth_l1_loss(rate(ends), rate(ended)) if k.any() else says.sum() * 0


def train(nights):
    torch.manual_seed(0)
    dice = np.random.default_rng(0)
    network = Network()
    best = torch.optim.AdamW(network.parameters(), lr=RATE, weight_decay=DECAY)
    steps = len(nights) // TOGETHER
    pace = torch.optim.lr_scheduler.OneCycleLR(best, RATE, total_steps=ROUNDS * steps, pct_start=WARM_UP)
    begun = time.time()
    network.train()
    for k in range(ROUNDS):
        order, errors = dice.permutation(len(nights)), []
        for i in range(steps):
            x, *told = pieces([nights[j] for j in order[i * TOGETHER:(i + 1) * TOGETHER]], dice)
            a, b, c = wrong(network(x), *told)
            best.zero_grad()
            (a + b + .3 * c).backward()
            nn.utils.clip_grad_norm_(network.parameters(), 1)
            best.step()
            pace.step()
            errors.append([a.item(), b.item(), c.item()])
        if k % 5 == 4 or k in (0, ROUNDS - 1): print("round %d: %s, %.0f s" % (k + 1, np.round(np.mean(errors, 0), 3), time.time() - begun), flush=True)
    return network.eval()


if __name__ == "__main__":
    folder, out = sys.argv[1:]
    with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "kept-apart.txt")) as f: apart = set(f.read().split())
    nights = {name: night for name, night in P.read(folder).items() if name not in apart and P.hours(night) >= SLEEP and len(night["beats"]) > BEATS}
    print(len(nights), "nights to learn from", flush=True)
    with multiprocessing.get_context("fork").Pool(4) as pool: prepared = pool.map(ready, nights.items(), chunksize=8)
    torch.set_num_threads(4)
    data = P.pack(train(prepared).layers())
    with open(out, "wb") as f: f.write(data)
    print(out, len(data), "bytes")
