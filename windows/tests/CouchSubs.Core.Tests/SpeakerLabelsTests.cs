// SPDX-License-Identifier: AGPL-3.0-only

using System.Text.Json;

namespace CouchSubs.Core.Tests;

/// <summary>
/// Bozuk okunan konuşan etiketinin bilinen adla onarımı (#1735 g1209): Mac/iPhone SpeakerLabelsTests ve Android
/// SpeakerLabelsTest ile aynı ortak deneme dosyası (speaker-labels.json).
/// </summary>
public class SpeakerLabelsTests
{
    [Fact]
    public void SharedCases()
    {
        using var fixture = JsonDocument.Parse(File.ReadAllText(PackFixtures.Path("speaker-labels.json")));
        var count = 0;
        foreach (var item in fixture.RootElement.EnumerateArray())
        {
            count++;
            var name = item.GetProperty("name").GetString()!;
            var labels = new SpeakerLabels();
            foreach (var source in item.GetProperty("learn").EnumerateArray()) labels.Learn(source.GetString()!);
            foreach (var step in item.GetProperty("steps").EnumerateArray())
            {
                var line = step.GetProperty("line").GetString()!;
                var repaired = labels.Repair(line).Text;
                Assert.True(step.GetProperty("expect").GetString() == repaired, $"{name}: {line} → {repaired}");
            }
        }
        Assert.True(count >= 8);
    }

    [Fact]
    public void Similarity()
    {
        Assert.Equal(0.6, SpeakerLabels.Similarity("cecal", "local"), 9);
        Assert.Equal(0, SpeakerLabels.Similarity("", "abc"), 9);
        Assert.Equal(1, SpeakerLabels.Similarity("abc", "abc"), 9);
    }
}
