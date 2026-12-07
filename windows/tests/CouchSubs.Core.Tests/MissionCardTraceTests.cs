// SPDX-License-Identifier: AGPL-3.0-only

using System.Text.Json;
using CouchSubs.Core;
using Xunit;

namespace CouchSubs.Core.Tests;

/// <summary>
/// Harita kartının tanı satırı (<see cref="MissionCard.Trace"/>, #1717): satırların karedeki kutuları, kartta ne oldukları,
/// kartın tanınıp tanınmadığı ve blokları. Ortak deneme dosyası core/Tests/CouchSubsCoreTests/Fixtures/card-trace.json
/// (Mac MissionCardTraceTests.swift ve Android MissionCardTraceTest.kt aynı dosyayı okur).
/// </summary>
public class MissionCardTraceTests
{
    [Fact]
    public void SharedVectors()
    {
        using var fixture = JsonDocument.Parse(File.ReadAllText(PackFixtures.Path("card-trace.json")));
        foreach (var vector in fixture.RootElement.GetProperty("cases").EnumerateArray())
        {
            List<TextLine> lines = [.. vector.GetProperty("lines").EnumerateArray().Select(line =>
            {
                var b = line.GetProperty("box").EnumerateArray().Select(v => v.GetDouble()).ToArray();
                return new TextLine(line.GetProperty("text").GetString()!, new TextBox(b[0], b[1], b[2], b[3]));
            })];
            var cards = MissionCard.Find(lines);
            var groups = cards.SelectMany(card => MissionCard.Groups(card, lines)).ToList();
            var expected = vector.GetProperty("expected");
            Assert.Equal(expected.ValueKind == JsonValueKind.Null ? null : expected.GetString(), MissionCard.Trace(lines, cards, groups));
        }
    }

    [Fact]
    public void BoxesArePlacedInTheFrame()
    {
        List<TextLine> lines =
        [
            new("STEAL THE CAR FOR RAUL", new TextBox(0.0, 0.0, 0.5, 0.1)),
            new("Brian's contact wants a car stolen from a", new TextBox(0.0, 0.12, 0.8, 0.18)),
            new("chop shop in Salton before he'll agree to meet.", new TextBox(0.0, 0.19, 0.82, 0.25)),
        ];
        var trace = MissionCard.Trace(lines, [], [], new TextBox(0.5, 0.5, 1.0, 1.0));
        Assert.NotNull(trace);
        Assert.Contains("- \"STEAL THE CAR FOR RA\" 0.500,0.500 0.250×0.050", trace);
    }
}
