"""SnaPlan's platform-neutral vector catalog, expressed on a 24-unit grid.

Android caches the commands and renders them using Canvas/Path. Keeping the
geometry independent of Android lets desktop previews and export tools use
exactly the same symbols; it also permits bounds/operation tests on the host.
"""
import json
import math


def line(*coordinates):
    commands = [['M',*coordinates[:2]]]
    commands.extend(['L',*coordinates[i:i+2]] for i in range(2,len(coordinates),2))
    return ['path',commands]


def geometry(kind):
    round_rect = lambda *values: ['round_rect',*values]
    circle = lambda *values: ['circle',*values]
    path = lambda *commands: ['path',list(commands)]
    symbols = {
        'tasks':[round_rect(3,3,21,21,4,4),line(7,12,10.5,15.5,17,8.5)],
        'calendar':[round_rect(3,5,21,22,3,3),line(3,10,21,10),line(8,2,8,7),line(16,2,16,7)],
        'repeat':[path(['M',4.5,9],['C',6,3,14,1,19,7.5]),line(19,3,19,8,14,8),
                  path(['M',19.5,15],['C',18,21,10,23,5,16.5]),line(5,21,5,16,10,16)],
        'add':[circle(12,12,9.5),line(7,12,17,12),line(12,7,12,17)],
        'chat':[path(['M',6,3],['L',18,3],['Q',22,3,22,7],['L',22,16],['Q',22,20,18,20],
                     ['L',9,20],['L',3,23],['L',3,18],['Q',2,17,2,15],['L',2,7],['Q',2,3,6,3]),
                line(7,8.5,17,8.5),line(7,13.5,14,13.5)],
        'close':[line(6,6,18,18),line(18,6,6,18)],
        'send':[line(5,12,12,5,19,12),line(12,5,12,21)],
        'delete':[round_rect(6,7,18,22,2,2),line(3,6,21,6),line(9,6,9,2,15,2,15,6),
                  line(10,10,10,18),line(14,10,14,18)],
        'back':[line(15,4,7,12,15,20)],
        'down':[line(4,8,12,16,20,8)],
        'next':[line(9,4,17,12,9,20)],
        'clock':[circle(12,12,9.5),line(12,6,12,12,16.5,14.5)],
        'pin':[path(['M',12,22],['C',9,18,4,13,4,9],['C',4,-1,20,-1,20,9],['C',20,13,15,18,12,22]),circle(12,8.5,2.7)],
        'bell':[path(['M',5,17],['Q',7,14,7,9],['C',7,2,17,2,17,9],['Q',17,14,19,17],['Z']),
                ['arc',9,17,15,23,20,140],line(12,2,12,3.5)],
        'edit':[line(4,20,5.5,14.5,16,4,20,8,9.5,18.5,4,20),line(13.5,6.5,17.5,10.5)],
        'camera':[round_rect(2,6,22,21,3,3),circle(12,13,4),line(7,6,8,3,16,3,17,6)],
        'image':[round_rect(2.5,4,21.5,20,3,3),circle(8,9,1.4),line(3,17,9,12,13,16,17,12.5,21,16)],
        'warning':[line(12,2.5,22,21,2,21,12,2.5),line(12,8,12,13),circle(12,17,.35)],
        'info':[circle(12,12,9.5),line(12,10.5,12,17),circle(12,6.7,.35)],
        'check':[line(4,12,9.5,17,20,6)],
    }
    if kind=='star':
        points=[]
        for i in range(10):
            angle=math.radians(-90+i*36)
            radius=9.5 if i%2==0 else 4.3
            points.append(['M' if i==0 else 'L',12+math.cos(angle)*radius,12+math.sin(angle)*radius])
        return [path(*points,['Z'])]
    if kind=='settings':
        points=[]
        for i in range(32):
            angle=math.radians(i*11.25-5.625)
            radius=9.5 if i%4<2 else 7.5
            points.append(['M' if i==0 else 'L',12+math.cos(angle)*radius,12+math.sin(angle)*radius])
        return [path(*points,['Z']),circle(12,12,3)]
    return symbols.get(kind,[])


def commands(kind):
    return json.dumps(geometry(kind),ensure_ascii=False,separators=(',',':'),allow_nan=False)
